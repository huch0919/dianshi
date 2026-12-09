package com.dianshi.bootstrap.notify;

import java.util.List;
import java.util.Optional;

import com.dianshi.ops.notify.NotifyAudiencePort;
import com.dianshi.ops.notify.SubscribeMessageService;
import com.dianshi.ops.notify.SubscribeMessageService.NotifyMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T058：订阅消息事件消费适配验收（SubscribeMessageService 与接收人端口均为 mock）。
 *
 * <ul>
 *   <li>审核结果 / 退款进展 / 开课提醒 / 确认催办四类事件 → 正确的接收人与模板字段；</li>
 *   <li>未订阅（deliver 返回 false）不报错；同一事件重复消费入参一致，交由服务去重；</li>
 *   <li>未知事件类型与字段缺失一律确认跳过。</li>
 * </ul>
 */
class NotifyEventConsumerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SubscribeMessageService notifyService;
    private NotifyAudiencePort audiencePort;
    private NotifyEventConsumer consumer;

    @BeforeEach
    void setUp() {
        notifyService = mock(SubscribeMessageService.class);
        audiencePort = mock(NotifyAudiencePort.class);
        consumer = new NotifyEventConsumer(notifyService, audiencePort);
    }

    @Test
    @DisplayName("审核通过：下发教师本人 VERIFY_RESULT，携带申请号与结果")
    void verifyResultApprovedMapsToTeacher() throws Exception {
        when(audiencePort.findAccountNo(1001L)).thenReturn(Optional.of("AC1001"));

        boolean handled = consumer.dispatch("VERIFY_RESULT", json("""
                {"eventType":"VERIFY_RESULT","teacherAccountId":1001,"applicationNo":"AP001",
                 "result":"APPROVED"}
                """));

        assertThat(handled).isTrue();
        NotifyMessage message = captureSingleMessage();
        assertThat(message.receiverAccountId()).isEqualTo(1001L);
        assertThat(message.accountNo()).isEqualTo("AC1001");
        assertThat(message.eventType()).isEqualTo("VERIFY_RESULT");
        assertThat(message.bizRef()).isEqualTo("AP001");
        assertThat(message.page()).isEqualTo("pages/teacher/onboarding");
        assertThat(message.data()).containsEntry("applicationNo", "AP001")
                .containsEntry("result", "审核通过")
                .doesNotContainKey("reason");
    }

    @Test
    @DisplayName("审核驳回：结果文案为未通过，并携带截断后的驳回原因")
    void verifyResultRejectedCarriesReason() throws Exception {
        when(audiencePort.findAccountNo(1001L)).thenReturn(Optional.of("AC1001"));

        consumer.dispatch("VERIFY_RESULT", json("""
                {"eventType":"VERIFY_RESULT","teacherAccountId":1001,"applicationNo":"AP002",
                 "result":"REJECTED","reason":"资质材料不清晰，请重新上传清晰的原件照片"}
                """));

        NotifyMessage message = captureSingleMessage();
        assertThat(message.data()).containsEntry("result", "审核未通过");
        assertThat(message.data().get("reason")).hasSize(20);
    }

    @Test
    @DisplayName("退款完成：按订单解析家长并翻译为 REFUND_PROGRESS")
    void refundCompletedMapsToGuardian() throws Exception {
        when(audiencePort.findGuardianAccountIdByOrderNo("O001")).thenReturn(Optional.of(2002L));
        when(audiencePort.findAccountNo(2002L)).thenReturn(Optional.of("AC2002"));

        boolean handled = consumer.dispatch("REFUND_COMPLETED", json("""
                {"eventType":"REFUND_COMPLETED","refundNo":"RF001","orderNo":"O001","amountCents":19900}
                """));

        assertThat(handled).isTrue();
        NotifyMessage message = captureSingleMessage();
        assertThat(message.receiverAccountId()).isEqualTo(2002L);
        assertThat(message.eventType()).isEqualTo("REFUND_PROGRESS");
        assertThat(message.bizRef()).isEqualTo("O001");
        assertThat(message.page()).isEqualTo("pages/parent/order-detail");
        assertThat(message.data()).containsEntry("result", "退款成功")
                .containsEntry("amount", "199.00 元");
    }

    @Test
    @DisplayName("退款失败：同一接收人映射，结果文案为失败处理中")
    void refundFailedMapsToFailureText() throws Exception {
        when(audiencePort.findGuardianAccountIdByOrderNo("O002")).thenReturn(Optional.of(2002L));
        when(audiencePort.findAccountNo(2002L)).thenReturn(Optional.of("AC2002"));

        consumer.dispatch("REFUND_FAILED", json("""
                {"eventType":"REFUND_FAILED","refundNo":"RF002","orderNo":"O002","failCode":"X"}
                """));

        NotifyMessage message = captureSingleMessage();
        assertThat(message.eventType()).isEqualTo("REFUND_PROGRESS");
        assertThat(message.data()).containsEntry("result", "退款失败，处理中");
    }

    @Test
    @DisplayName("开课提醒：同时下发给课次家长与教师，页面各自对应")
    void lessonReminderMapsToBothParties() throws Exception {
        when(audiencePort.findGuardianAccountIdByLessonNo("L001")).thenReturn(Optional.of(3003L));
        when(audiencePort.findTeacherAccountIdByLessonNo("L001")).thenReturn(Optional.of(4004L));
        when(audiencePort.findAccountNo(3003L)).thenReturn(Optional.of("AC3003"));
        when(audiencePort.findAccountNo(4004L)).thenReturn(Optional.of("AC4004"));

        consumer.dispatch("LESSON_REMINDER", json("""
                {"eventType":"LESSON_REMINDER","lessonNo":"L001","orderNo":"O001",
                 "startAt":"2026-12-09T11:00:00Z"}
                """));

        ArgumentCaptor<NotifyMessage> captor = ArgumentCaptor.forClass(NotifyMessage.class);
        verify(notifyService, times(2)).deliver(captor.capture());
        List<NotifyMessage> messages = captor.getAllValues();
        assertThat(messages).extracting(NotifyMessage::receiverAccountId)
                .containsExactly(3003L, 4004L);
        assertThat(messages).extracting(NotifyMessage::page)
                .containsExactly("pages/parent/order-detail", "pages/teacher/schedule");
        assertThat(messages).allSatisfy(message -> {
            assertThat(message.eventType()).isEqualTo("LESSON_REMINDER");
            assertThat(message.bizRef()).isEqualTo("O001");
            assertThat(message.data()).containsEntry("lessonNo", "L001")
                    .containsEntry("dateTime", "2026-12-09 19:00");
        });
    }

    @Test
    @DisplayName("确认消课催办：只下发给家长，跳转确认页")
    void confirmNudgeMapsToGuardianOnly() throws Exception {
        when(audiencePort.findGuardianAccountIdByLessonNo("L002")).thenReturn(Optional.of(3003L));
        when(audiencePort.findAccountNo(3003L)).thenReturn(Optional.of("AC3003"));

        consumer.dispatch("CONFIRM_LESSON_NUDGE", json("""
                {"eventType":"CONFIRM_LESSON_NUDGE","lessonNo":"L002","orderNo":"O002",
                 "deadline":"2026-12-10T02:30:00Z"}
                """));

        NotifyMessage message = captureSingleMessage();
        assertThat(message.receiverAccountId()).isEqualTo(3003L);
        assertThat(message.eventType()).isEqualTo("CONFIRM_LESSON_NUDGE");
        assertThat(message.page()).isEqualTo("pages/parent/lesson-confirm");
        assertThat(message.data()).containsEntry("dateTime", "2026-12-10 10:30");
        verify(audiencePort, never()).findTeacherAccountIdByLessonNo("L002");
    }

    @Test
    @DisplayName("未订阅：服务返回未下发也不抛异常（FR-115）")
    void unsubscribedReceiverDoesNotThrow() throws Exception {
        when(audiencePort.findAccountNo(1001L)).thenReturn(Optional.of("AC1001"));
        when(notifyService.deliver(any())).thenReturn(false);

        boolean handled = consumer.dispatch("VERIFY_RESULT", json("""
                {"eventType":"VERIFY_RESULT","teacherAccountId":1001,"applicationNo":"AP003",
                 "result":"APPROVED"}
                """));

        assertThat(handled).isTrue();
        verify(notifyService).deliver(any());
    }

    @Test
    @DisplayName("重复消费：两次翻译入参完全一致，由服务端去重键保证只下发一次")
    void duplicateConsumptionProducesIdenticalMessage() throws Exception {
        when(audiencePort.findAccountNo(2002L)).thenReturn(Optional.of("AC2002"));
        when(audiencePort.findGuardianAccountIdByOrderNo("O003")).thenReturn(Optional.of(2002L));
        JsonNode payload = json("""
                {"eventType":"REFUND_COMPLETED","refundNo":"RF003","orderNo":"O003","amountCents":5000}
                """);

        consumer.dispatch("REFUND_COMPLETED", payload);
        consumer.dispatch("REFUND_COMPLETED", payload);

        ArgumentCaptor<NotifyMessage> captor = ArgumentCaptor.forClass(NotifyMessage.class);
        verify(notifyService, times(2)).deliver(captor.capture());
        List<NotifyMessage> messages = captor.getAllValues();
        assertThat(messages.get(0)).isEqualTo(messages.get(1));
    }

    @Test
    @DisplayName("未知事件类型：确认跳过，不查接收人也不下发")
    void unknownEventTypeIsSkipped() throws Exception {
        boolean handled = consumer.dispatch("SETTLE_COMPLETED", json("""
                {"eventType":"SETTLE_COMPLETED","lessonNo":"L001"}
                """));

        assertThat(handled).isFalse();
        verifyNoInteractions(notifyService, audiencePort);
    }

    @Test
    @DisplayName("字段缺失：只记日志跳过，不报错")
    void missingFieldsAreSkipped() throws Exception {
        boolean handled = consumer.dispatch("VERIFY_RESULT", json("""
                {"eventType":"VERIFY_RESULT","applicationNo":"AP004","result":"APPROVED"}
                """));

        assertThat(handled).isTrue();
        verify(notifyService, never()).deliver(any());
        verifyNoInteractions(audiencePort);
    }

    private NotifyMessage captureSingleMessage() {
        ArgumentCaptor<NotifyMessage> captor = ArgumentCaptor.forClass(NotifyMessage.class);
        verify(notifyService).deliver(captor.capture());
        return captor.getValue();
    }

    private static JsonNode json(String body) throws Exception {
        return OBJECT_MAPPER.readTree(body);
    }
}
