package com.dianshi.settlement.settle;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.reconcile.ReconcileBatchRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T058 结算消费端验收：结算额 = unit_price − round(unit_price × fee_bps / 10000)，
 * 写两条台账（LESSON_SETTLE 到手 / PLATFORM_FEE 服务费）并发布 SETTLE_COMPLETED；
 * 重复投递（幂等键已存在）不重复记账、不重复发事件；当日对账 DIFF 阻断结算。
 */
class SettleConsumerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private LedgerRepository ledgerRepository;
    private OutboxPublisher outboxPublisher;
    private SettlementAuditListener auditListener;
    private ReconcileBatchRepository reconcileRepository;
    private SettleConsumer consumer;

    @BeforeEach
    void setUp() {
        ledgerRepository = mock(LedgerRepository.class);
        outboxPublisher = mock(OutboxPublisher.class);
        auditListener = mock(SettlementAuditListener.class);
        reconcileRepository = mock(ReconcileBatchRepository.class);
        when(reconcileRepository.hasDiff(any(LocalDate.class))).thenReturn(false);
        consumer = new SettleConsumer(ledgerRepository, outboxPublisher, auditListener,
                reconcileRepository, new TransactionTemplate(inMemoryTransactionManager()));
    }

    @Test
    void settlesNetAndFeeAndPublishesCompletedOnce() {
        consumer.onLessonConfirmed(payload("O1", "L1", 10000, 1200));

        ArgumentCaptor<LedgerEntry> entries = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(ledgerRepository, org.mockito.Mockito.times(2)).insert(entries.capture());
        List<LedgerEntry> captured = entries.getAllValues();

        LedgerEntry settle = captured.stream()
                .filter(entry -> "LESSON_SETTLE".equals(entry.entryType())).findFirst().orElseThrow();
        assertThat(settle.amount()).as("结算额 = 10000 − round(10000 × 1200 / 10000)").isEqualTo(8800);
        assertThat(settle.party()).isEqualTo("TEACHER");
        assertThat(settle.idemKey()).isEqualTo("O1:settle:L1");

        LedgerEntry fee = captured.stream()
                .filter(entry -> "PLATFORM_FEE".equals(entry.entryType())).findFirst().orElseThrow();
        assertThat(fee.amount()).isEqualTo(1200);
        assertThat(fee.party()).isEqualTo("PLATFORM");
        assertThat(fee.idemKey()).isEqualTo("O1:fee:L1");

        verify(outboxPublisher).publish(eq("SETTLE_COMPLETED"), eq("L1"), any());
        verify(auditListener).settleRecorded("O1", "L1", 8800, 1200, 1200);
    }

    @Test
    void duplicateDeliveryDoesNotSettleAgain() {
        when(ledgerRepository.findByIdemKey("O1:settle:L1")).thenReturn(Optional.of(
                new LedgerEntry("LS1", "O1", "L1", "LESSON_SETTLE", 1, 8800, 1200,
                        "TEACHER", null, "O1:settle:L1", java.time.Instant.now())));

        consumer.onLessonConfirmed(payload("O1", "L1", 10000, 1200));

        verify(ledgerRepository, never()).insert(any());
        verify(outboxPublisher, never()).publish(anyString(), anyString(), any());
    }

    @Test
    void reconcileDiffBlocksSettlement() {
        when(reconcileRepository.hasDiff(LocalDate.now(ZoneOffset.UTC))).thenReturn(true);

        assertThatThrownBy(() -> consumer.onLessonConfirmed(payload("O1", "L1", 10000, 1200)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("对账差异");
        verify(ledgerRepository, never()).insert(any());
    }

    @Test
    void malformedPayloadIsRejectedForRetry() {
        assertThatThrownBy(() -> consumer.onLessonConfirmed(payload("O1", "", 10000, 1200)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private JsonNode payload(String orderNo, String lessonNo, long unitPrice, int feeBps) {
        return objectMapper.createObjectNode()
                .put("eventType", "LESSON_CONFIRMED")
                .put("orderNo", orderNo)
                .put("lessonNo", lessonNo)
                .put("unitPrice", unitPrice)
                .put("platformFeeBps", feeBps);
    }

    /** 同步执行的事务管理器：单测不依赖真实数据源。 */
    private static PlatformTransactionManager inMemoryTransactionManager() {
        return new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                // no-op
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                // no-op
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                // no-op
            }
        };
    }
}
