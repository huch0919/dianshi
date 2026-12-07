package com.dianshi.reputation.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.idempotency.IdempotencyRecord;
import com.dianshi.common.idempotency.IdempotencyRepository;
import com.dianshi.common.idempotency.IdempotencyStore;
import com.dianshi.common.mq.OutboxPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * T106 验收（积分兑换服务，无需数据库）：
 * <ul>
 *   <li>{@code itemType} 白名单外（如 CASH）返回 422 且不扣分；</li>
 *   <li>可用积分不足返回 409 且不落库；</li>
 *   <li>同类权益生效期内重复兑换返回 409；</li>
 *   <li>成功后 {@code remainingPoints = score − Σcost_points}；</li>
 *   <li>幂等键 {@code teacherNo:redeem:{itemType}:{requestId}} 重放首次结果。</li>
 * </ul>
 */
class CreditRedemptionServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T00:00:00Z");
    private static final long TEACHER_ID = 777L;
    private static final String TEACHER_NO = "T-777";

    private CreditLedger creditLedger;
    private CreditLedgerRepository ledgerRepository;
    private InMemoryRedemptionRepository redemptionRepository;
    private OutboxPublisher outboxPublisher;
    private CreditRedemptionService service;

    @BeforeEach
    void setUp() {
        creditLedger = mock(CreditLedger.class);
        ledgerRepository = mock(CreditLedgerRepository.class);
        redemptionRepository = new InMemoryRedemptionRepository();
        outboxPublisher = mock(OutboxPublisher.class);
        when(outboxPublisher.publish(anyString(), anyString(), any())).thenReturn(1L);
        when(ledgerRepository.findLatestSnapshot(anyLong(), any())).thenReturn(Optional.empty());

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        IdempotencyEngine engine = new IdempotencyEngine(
                new MemoryIdempotencyRepository(), new MemoryIdempotencyStore(), mapper, 60, 24);
        service = new CreditRedemptionService(creditLedger, ledgerRepository,
                redemptionRepository, engine, outboxPublisher);
    }

    @Test
    @DisplayName("白名单外 itemType（CASH）返回 422，且不扣分、不落库、不发事件")
    void rejectsNonWhitelistedItem() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(1000);

        assertThatThrownBy(() -> service.redeem(TEACHER_NO, TEACHER_ID,
                new CreditRedemptionService.CreditRedemptionRequest("CASH"), "req-1", NOW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CREDIT_ITEM_NOT_ALLOWED));

        assertThat(redemptionRepository.findByTeacher(TEACHER_ID)).isEmpty();
        verify(outboxPublisher, never()).publish(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("可用积分不足返回 409 且不扣减")
    void insufficientPointsRejected() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(50);

        assertThatThrownBy(() -> redeem("EXPOSURE_QUOTA", "req-2"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CREDIT_INSUFFICIENT));

        assertThat(redemptionRepository.findByTeacher(TEACHER_ID)).isEmpty();
    }

    @Test
    @DisplayName("同类权益生效期内重复兑换返回 409")
    void duplicateActiveItemRejected() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(1000);
        redemptionRepository.seed(applied("CR-old", CreditRedemption.ItemType.EXPOSURE_QUOTA, 100,
                NOW.minus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(10))));

        assertThatThrownBy(() -> redeem("EXPOSURE_QUOTA", "req-3"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CREDIT_ITEM_ACTIVE));

        assertThat(redemptionRepository.findByTeacher(TEACHER_ID)).hasSize(1);
    }

    @Test
    @DisplayName("过期记录不阻断新兑换；remainingPoints = score − Σcost_points")
    void expiredItemDoesNotBlockAndRemainingIsComputed() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(1000);
        // 历史已消耗 100（已过期）：仍计入 Σcost_points
        redemptionRepository.seed(applied("CR-expired", CreditRedemption.ItemType.EXPOSURE_QUOTA, 100,
                NOW.minus(Duration.ofDays(40)), NOW.minus(Duration.ofDays(1))));

        CreditRedemption result = redeem("EXPOSURE_QUOTA", "req-4");

        assertThat(result.status()).isEqualTo(CreditRedemption.Status.APPLIED);
        assertThat(result.costPoints()).isEqualTo(100);
        assertThat(result.remainingPoints()).isEqualTo(1000 - 100 - 100);
        // 旧的过期记录已置 EXPIRED，新记录 APPLIED
        assertThat(redemptionRepository.findByTeacher(TEACHER_ID))
                .filteredOn(r -> r.status() == CreditRedemption.Status.EXPIRED).hasSize(1);
        verify(outboxPublisher, times(1)).publish(eq(CreditRedemptionService.EVENT_BENEFIT_APPLIED),
                eq(TEACHER_NO), any());
    }

    @Test
    @DisplayName("多类权益可分别兑换，剩余积分按 Σcost_points 累计")
    void multipleItemTypesAccumulate() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(1000);

        CreditRedemption exposure = redeem("EXPOSURE_QUOTA", "req-5");
        CreditRedemption priority = redeem("PRIORITY_BOOST", "req-6");
        CreditRedemption feeTier = redeem("FEE_TIER", "req-7");

        assertThat(exposure.remainingPoints()).isEqualTo(900);
        assertThat(priority.remainingPoints()).isEqualTo(700);
        assertThat(feeTier.remainingPoints()).isEqualTo(400);
        // FEE_TIER 无到期时间
        assertThat(feeTier.expiresAt()).isNull();
        assertThat(feeTier.benefitValue()).isEqualTo("T2");
    }

    @Test
    @DisplayName("幂等键重放：同一 requestId 只落一次库、只发一次事件")
    void idempotentReplay() {
        when(creditLedger.replayScoreAt(TEACHER_ID, NOW)).thenReturn(1000);

        CreditRedemption first = redeem("EXPOSURE_QUOTA", "same-request");
        CreditRedemption replay = redeem("EXPOSURE_QUOTA", "same-request");

        assertThat(replay.redemptionNo()).isEqualTo(first.redemptionNo());
        assertThat(replay.remainingPoints()).isEqualTo(first.remainingPoints());
        assertThat(redemptionRepository.findByTeacher(TEACHER_ID)).hasSize(1);
        verify(outboxPublisher, times(1)).publish(anyString(), eq(TEACHER_NO), any());
    }

    private CreditRedemption redeem(String itemType, String requestId) {
        return service.redeem(TEACHER_NO, TEACHER_ID,
                new CreditRedemptionService.CreditRedemptionRequest(itemType), requestId, NOW);
    }

    private static CreditRedemption applied(String no, CreditRedemption.ItemType type, int cost,
                                            Instant from, Instant expiresAt) {
        return new CreditRedemption(null, no, TEACHER_ID, type, cost, null, "x",
                CreditRedemption.Status.APPLIED, from, expiresAt, null);
    }

    /** 内存兑换仓储（测试不依赖数据库）。 */
    private static final class InMemoryRedemptionRepository implements CreditRedemptionRepository {
        private final List<CreditRedemption> rows = new ArrayList<>();
        private final AtomicLong sequence = new AtomicLong();

        void seed(CreditRedemption redemption) {
            rows.add(withId(redemption, sequence.incrementAndGet()));
        }

        @Override
        public CreditRedemption save(CreditRedemption redemption) {
            CreditRedemption stored = withId(redemption, sequence.incrementAndGet());
            rows.add(stored);
            return stored;
        }

        @Override
        public Optional<CreditRedemption> findActive(long teacherId, CreditRedemption.ItemType itemType,
                                                     Instant now) {
            return rows.stream()
                    .filter(r -> r.teacherId() == teacherId && r.itemType() == itemType)
                    .filter(CreditRedemption::active)
                    .filter(r -> r.expiresAt() == null || r.expiresAt().isAfter(now))
                    .findFirst();
        }

        @Override
        public int expireStale(long teacherId, CreditRedemption.ItemType itemType, Instant now) {
            int updated = 0;
            for (int i = 0; i < rows.size(); i++) {
                CreditRedemption r = rows.get(i);
                if (r.teacherId() == teacherId && r.itemType() == itemType && r.active()
                        && r.expiresAt() != null && !r.expiresAt().isAfter(now)) {
                    rows.set(i, new CreditRedemption(r.id(), r.redemptionNo(), r.teacherId(), r.itemType(),
                            r.costPoints(), r.snapshotId(), r.benefitValue(),
                            CreditRedemption.Status.EXPIRED, r.effectiveFrom(), r.expiresAt(), null));
                    updated++;
                }
            }
            return updated;
        }

        @Override
        public int sumCostPoints(long teacherId) {
            return rows.stream().filter(r -> r.teacherId() == teacherId)
                    .mapToInt(CreditRedemption::costPoints).sum();
        }

        @Override
        public List<CreditRedemption> findByTeacher(long teacherId) {
            return rows.stream().filter(r -> r.teacherId() == teacherId)
                    .sorted(Comparator.comparing(CreditRedemption::effectiveFrom).reversed()
                            .thenComparing(CreditRedemption::id, Comparator.<Long>reverseOrder()))
                    .toList();
        }

        private static CreditRedemption withId(CreditRedemption r, long id) {
            return new CreditRedemption(id, r.redemptionNo(), r.teacherId(), r.itemType(), r.costPoints(),
                    r.snapshotId(), r.benefitValue(), r.status(), r.effectiveFrom(), r.expiresAt(),
                    r.remainingPoints());
        }
    }

    /** 幂等记录内存实现（并发语义与 JDBC 版一致）。 */
    private static final class MemoryIdempotencyRepository implements IdempotencyRepository {
        private final Map<String, IdempotencyRecord> records = new HashMap<>();

        @Override
        public Optional<IdempotencyRecord> find(String idemKey) {
            return Optional.ofNullable(records.get(idemKey));
        }

        @Override
        public boolean insert(IdempotencyRecord record) {
            if (records.containsKey(record.idemKey())) {
                return false;
            }
            records.put(record.idemKey(), record);
            return true;
        }

        @Override
        public int markSucceeded(String idemKey, String resultRef) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing == null || existing.finished()) {
                return 0;
            }
            records.put(idemKey, new IdempotencyRecord(existing.idemKey(), existing.scope(),
                    existing.requestHash(), resultRef, existing.createdAt()));
            return 1;
        }

        @Override
        public int deleteUnfinished(String idemKey) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing != null && !existing.finished()) {
                records.remove(idemKey);
                return 1;
            }
            return 0;
        }
    }

    private static final class MemoryIdempotencyStore implements IdempotencyStore {
        private final Map<String, String> locks = new HashMap<>();
        private final Map<String, String> results = new HashMap<>();

        @Override
        public boolean acquire(String lockKey, String requestHash, Duration ttl) {
            return locks.putIfAbsent(lockKey, requestHash) == null;
        }

        @Override
        public String lockHash(String lockKey) {
            return locks.get(lockKey);
        }

        @Override
        public void putResult(String resultRef, String payload, Duration ttl) {
            results.put(resultRef, payload);
        }

        @Override
        public Optional<String> getResult(String resultRef) {
            return Optional.ofNullable(results.get(resultRef));
        }

        @Override
        public void release(String lockKey) {
            locks.remove(lockKey);
        }
    }
}
