package com.dianshi.ops.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 002 移动端 T059：订阅消息用例（假 {@link WxTemplateClient}）。
 *
 * <ul>
 *   <li>同事件同接收人仅一条（Redis SETNX 前置去重）；</li>
 *   <li>未订阅/未绑定微信时静默跳过，不报错（消息是增强通道，FR-115）；</li>
 *   <li>下发失败置 FAILED 且不影响业务调用方（不抛异常）。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class SubscribeMessageServiceTest {

    private static final long ACCOUNT_ID = 7L;
    private static final String ACCOUNT_NO = "AC7";
    private static final String OPENID = "openid-7";

    @Mock
    private SubscribeGrantRepository repository;

    @Mock
    private WxTemplateClient wxTemplateClient;

    @Mock
    private ObjectProvider<WxTemplateClient> wxTemplateClientProvider;

    @Mock
    private NotifyAudiencePort audiencePort;

    private NotifyProperties properties;
    private SubscribeMessageService service;

    @BeforeEach
    void setUp() {
        properties = new NotifyProperties();
        properties.setEnabled(true);
        properties.setLessonReminder("TPL-LESSON");
        service = new SubscribeMessageService(repository, properties, wxTemplateClientProvider, audiencePort);
        lenient().when(wxTemplateClientProvider.getIfAvailable()).thenReturn(wxTemplateClient);
    }

    @Test
    @DisplayName("成功下发并核销：SETNX 首次、票据 PENDING → SENT")
    void deliverConsumesPendingGrant() {
        when(repository.tryAcquireDedupe("LESSON_REMINDER", ACCOUNT_NO, "L001")).thenReturn(true);
        when(repository.findPending(ACCOUNT_ID, "LESSON_REMINDER", "L001")).thenReturn(Optional.of(grant(1L, "PENDING")));
        when(audiencePort.findOpenidByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(OPENID));
        when(wxTemplateClient.send(OPENID, "TPL-LESSON", Map.of("thing1", "数学"), "pages/parent/home")).thenReturn(true);
        when(repository.markSent(org.mockito.ArgumentMatchers.eq(1L), any(Instant.class))).thenReturn(true);

        boolean sent = service.deliver(message("LESSON_REMINDER"));

        assertThat(sent).isTrue();
        verify(repository).markSent(org.mockito.ArgumentMatchers.eq(1L), any(Instant.class));
    }

    @Test
    @DisplayName("同一事件同接收人重复触发：SETNX 已存在则不再下发（仅一条）")
    void duplicateEventIsSkipped() {
        when(repository.tryAcquireDedupe(anyString(), anyString(), anyString())).thenReturn(false);

        boolean sent = service.deliver(message("LESSON_REMINDER"));

        assertThat(sent).isFalse();
        verify(wxTemplateClient, never()).send(anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("未订阅（无 PENDING 票据）静默跳过，不报错")
    void unsubscribedIsSilentlySkipped() {
        when(repository.tryAcquireDedupe(anyString(), anyString(), anyString())).thenReturn(true);
        when(repository.findPending(ACCOUNT_ID, "LESSON_REMINDER", "L001")).thenReturn(Optional.empty());

        assertThat(service.deliver(message("LESSON_REMINDER"))).isFalse();
        verify(wxTemplateClient, never()).send(anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("微信下发失败：置 FAILED，不抛异常（不影响业务推进）")
    void sendFailureMarksFailedWithoutThrowing() {
        when(repository.tryAcquireDedupe(anyString(), anyString(), anyString())).thenReturn(true);
        when(repository.findPending(ACCOUNT_ID, "LESSON_REMINDER", "L001")).thenReturn(Optional.of(grant(2L, "PENDING")));
        when(audiencePort.findOpenidByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(OPENID));
        when(wxTemplateClient.send(anyString(), anyString(), any(), any())).thenReturn(false);

        assertThat(service.deliver(message("LESSON_REMINDER"))).isFalse();
        verify(repository).markFailed(org.mockito.ArgumentMatchers.eq(2L), anyString());
        verify(repository, never()).markSent(org.mockito.ArgumentMatchers.anyLong(), any(Instant.class));
    }

    @Test
    @DisplayName("接收人未绑定微信：跳过且票据保持 PENDING（不误判失败）")
    void unboundReceiverSkipped() {
        when(repository.tryAcquireDedupe(anyString(), anyString(), anyString())).thenReturn(true);
        when(repository.findPending(ACCOUNT_ID, "LESSON_REMINDER", "L001")).thenReturn(Optional.of(grant(3L, "PENDING")));
        when(audiencePort.findOpenidByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThat(service.deliver(message("LESSON_REMINDER"))).isFalse();
        verify(repository, never()).markFailed(org.mockito.ArgumentMatchers.anyLong(), anyString());
        verify(repository, never()).markSent(org.mockito.ArgumentMatchers.anyLong(), any(Instant.class));
    }

    @Test
    @DisplayName("总开关关闭：直接跳过，不查库不下发")
    void disabledSwitchSkips() {
        properties.setEnabled(false);

        assertThat(service.deliver(message("LESSON_REMINDER"))).isFalse();
        verify(repository, never()).findPending(any(Long.class), anyString(), anyString());
    }

    private static SubscribeMessageService.NotifyMessage message(String eventType) {
        return new SubscribeMessageService.NotifyMessage(ACCOUNT_ID, ACCOUNT_NO, eventType, "L001",
                Map.of("thing1", "数学"), "pages/parent/home");
    }

    private static SubscribeGrantRecord grant(long id, String status) {
        Instant now = Instant.parse("2026-12-09T00:00:00Z");
        return new SubscribeGrantRecord(id, "SG" + id, ACCOUNT_ID, "LESSON_REMINDER", "TPL-LESSON",
                status, "L001", null, null, now, now);
    }
}
