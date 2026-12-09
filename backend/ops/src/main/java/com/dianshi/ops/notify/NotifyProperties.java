package com.dianshi.ops.notify;

import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 订阅消息配置（002 移动端 T014）：前缀 {@code dianshi.notify.*}。
 *
 * <p>模板 ID 一律取自配置（data-model §3「来自配置中心，不硬编码」）；
 * 未配置模板 ID 时对应事件跳过下发并记录失败原因，不影响业务状态推进（FR-115）。</p>
 */
@Component
@ConfigurationProperties(prefix = "dianshi.notify")
public class NotifyProperties {

    /** 订阅消息下发总开关。 */
    private boolean enabled = false;

    /** 课次提醒模板。 */
    private String lessonReminder = "";

    /** 家长确认消课提醒模板。 */
    private String confirmLessonNudge = "";

    /** 教师资质审核结果模板。 */
    private String verifyResult = "";

    /** 退款进度模板。 */
    private String refundProgress = "";

    /** 已支持的事件类型白名单（与运营文案一一对应）。 */
    public static final Set<String> EVENT_TYPES =
            Set.of("LESSON_REMINDER", "CONFIRM_LESSON_NUDGE", "VERIFY_RESULT", "REFUND_PROGRESS");

    /**
     * 按事件类型取模板 ID；未配置返回空串（调用方据此跳过下发）。
     */
    public String templateId(String eventType) {
        if (eventType == null) {
            return "";
        }
        return switch (eventType) {
            case "LESSON_REMINDER" -> lessonReminder;
            case "CONFIRM_LESSON_NUDGE" -> confirmLessonNudge;
            case "VERIFY_RESULT" -> verifyResult;
            case "REFUND_PROGRESS" -> refundProgress;
            default -> "";
        };
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getLessonReminder() {
        return lessonReminder;
    }

    public void setLessonReminder(String lessonReminder) {
        this.lessonReminder = lessonReminder == null ? "" : lessonReminder;
    }

    public String getConfirmLessonNudge() {
        return confirmLessonNudge;
    }

    public void setConfirmLessonNudge(String confirmLessonNudge) {
        this.confirmLessonNudge = confirmLessonNudge == null ? "" : confirmLessonNudge;
    }

    public String getVerifyResult() {
        return verifyResult;
    }

    public void setVerifyResult(String verifyResult) {
        this.verifyResult = verifyResult == null ? "" : verifyResult;
    }

    public String getRefundProgress() {
        return refundProgress;
    }

    public void setRefundProgress(String refundProgress) {
        this.refundProgress = refundProgress == null ? "" : refundProgress;
    }
}
