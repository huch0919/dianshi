package com.dianshi.bootstrap.notify;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.dianshi.ops.notify.NotifyAudiencePort;
import com.dianshi.ops.notify.SubscribeMessageService;
import com.dianshi.ops.notify.SubscribeMessageService.NotifyMessage;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 订阅消息事件消费适配（T058）：把 MQ 事件翻译为 {@link SubscribeMessageService#deliver} 调用。
 *
 * <ul>
 *   <li>VERIFY_RESULT → 教师本人（payload.teacherAccountId）；</li>
 *   <li>REFUND_COMPLETED / REFUND_FAILED → 订单/试课对应家长（统一翻译为 REFUND_PROGRESS）；</li>
 *   <li>LESSON_REMINDER → 课次家长 + 教师；CONFIRM_LESSON_NUDGE → 课次家长；</li>
 *   <li>接收人解析（账号 → accountNo、订单/课次 → 家长/教师账户）全部经
 *       {@link NotifyAudiencePort} 由 bootstrap 适配层完成，ops 不感知业务模块；</li>
 *   <li>未绑定微信、未订阅、模板缺失均由 {@link SubscribeMessageService#deliver} 静默跳过（FR-115），
 *       本类不抛业务异常；字段缺失或未知事件类型只记日志并确认跳过。</li>
 * </ul>
 */
@Component
public class NotifyEventConsumer {

    /** 本消费端能翻译的事件类型；其余事件（含 lesson-confirmed/settlement 主题上的其他事件）直接确认跳过。 */
    public static final Set<String> SUPPORTED_EVENT_TYPES = Set.of(
            "VERIFY_RESULT", "REFUND_COMPLETED", "REFUND_FAILED", "LESSON_REMINDER", "CONFIRM_LESSON_NUDGE");

    private static final Logger log = LoggerFactory.getLogger(NotifyEventConsumer.class);

    /** 模板展示时间统一按北京时间格式化（存储仍为 UTC）。 */
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"));
    /** 微信 thing 类字段上限 20 字，超出部分由服务端截断，避免整条消息被拒。 */
    private static final int THING_MAX_LENGTH = 20;

    private static final String PAGE_PARENT_ORDER_DETAIL = "pages/parent/order-detail";
    private static final String PAGE_PARENT_LESSON_CONFIRM = "pages/parent/lesson-confirm";
    private static final String PAGE_TEACHER_ONBOARDING = "pages/teacher/onboarding";
    private static final String PAGE_TEACHER_SCHEDULE = "pages/teacher/schedule";

    private final SubscribeMessageService notifyService;
    private final NotifyAudiencePort audiencePort;

    public NotifyEventConsumer(SubscribeMessageService notifyService, NotifyAudiencePort audiencePort) {
        this.notifyService = notifyService;
        this.audiencePort = audiencePort;
    }

    /**
     * 翻译并下发一条事件。
     *
     * @return false 表示未知事件类型（调用方确认跳过即可，不需要重投）
     */
    public boolean dispatch(String eventType, JsonNode payload) {
        if (eventType == null || payload == null) {
            return false;
        }
        if (!SUPPORTED_EVENT_TYPES.contains(eventType)) {
            return false;
        }
        switch (eventType) {
            case "VERIFY_RESULT" -> onVerifyResult(payload);
            case "REFUND_COMPLETED", "REFUND_FAILED" -> onRefundProgress(eventType, payload);
            case "LESSON_REMINDER" -> onLessonReminder(payload);
            case "CONFIRM_LESSON_NUDGE" -> onConfirmLessonNudge(payload);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- 事件翻译

    private void onVerifyResult(JsonNode payload) {
        long teacherAccountId = payload.path("teacherAccountId").asLong(0);
        String applicationNo = text(payload, "applicationNo");
        String result = text(payload, "result");
        if (teacherAccountId <= 0 || applicationNo == null || result == null) {
            log.debug("审核结果事件字段缺失，跳过 applicationNo={}", applicationNo);
            return;
        }
        Map<String, String> data = new LinkedHashMap<>();
        data.put("applicationNo", applicationNo);
        data.put("result", "APPROVED".equals(result) ? "审核通过" : "审核未通过");
        String reason = text(payload, "reason");
        if (reason != null) {
            data.put("reason", abbreviate(reason));
        }
        deliver(teacherAccountId, "VERIFY_RESULT", applicationNo, data, PAGE_TEACHER_ONBOARDING);
    }

    private void onRefundProgress(String eventType, JsonNode payload) {
        String orderNo = text(payload, "orderNo");
        String trialNo = text(payload, "trialNo");
        String bizRef = orderNo != null ? orderNo : trialNo;
        if (bizRef == null) {
            log.debug("退款事件缺少业务引用，跳过 eventType={}", eventType);
            return;
        }
        Optional<Long> guardian = orderNo != null
                ? audiencePort.findGuardianAccountIdByOrderNo(orderNo)
                : audiencePort.findGuardianAccountIdByTrialNo(trialNo);
        if (guardian.isEmpty()) {
            log.debug("退款事件未解析到家长账户，跳过 eventType={} bizRef={}", eventType, bizRef);
            return;
        }
        Map<String, String> data = new LinkedHashMap<>();
        data.put("bizNo", bizRef);
        data.put("result", "REFUND_COMPLETED".equals(eventType) ? "退款成功" : "退款失败，处理中");
        long amountCents = payload.path("amountCents").asLong(0);
        if (amountCents > 0) {
            data.put("amount", String.format(Locale.ROOT, "%.2f 元", amountCents / 100.0));
        }
        deliver(guardian.get(), "REFUND_PROGRESS", bizRef, data, PAGE_PARENT_ORDER_DETAIL);
    }

    private void onLessonReminder(JsonNode payload) {
        String lessonNo = text(payload, "lessonNo");
        if (lessonNo == null) {
            log.debug("开课提醒事件缺少 lessonNo，跳过");
            return;
        }
        String orderNo = text(payload, "orderNo");
        String bizRef = orderNo != null ? orderNo : lessonNo;
        Map<String, String> data = new LinkedHashMap<>();
        data.put("lessonNo", lessonNo);
        data.put("dateTime", displayTime(text(payload, "startAt")));
        audiencePort.findGuardianAccountIdByLessonNo(lessonNo)
                .ifPresent(accountId -> deliver(accountId, "LESSON_REMINDER", bizRef, data,
                        PAGE_PARENT_ORDER_DETAIL));
        audiencePort.findTeacherAccountIdByLessonNo(lessonNo)
                .ifPresent(accountId -> deliver(accountId, "LESSON_REMINDER", bizRef, data,
                        PAGE_TEACHER_SCHEDULE));
    }

    private void onConfirmLessonNudge(JsonNode payload) {
        String lessonNo = text(payload, "lessonNo");
        if (lessonNo == null) {
            log.debug("确认催办事件缺少 lessonNo，跳过");
            return;
        }
        String orderNo = text(payload, "orderNo");
        String bizRef = orderNo != null ? orderNo : lessonNo;
        Map<String, String> data = new LinkedHashMap<>();
        data.put("lessonNo", lessonNo);
        data.put("dateTime", displayTime(text(payload, "deadline")));
        audiencePort.findGuardianAccountIdByLessonNo(lessonNo)
                .ifPresent(accountId -> deliver(accountId, "CONFIRM_LESSON_NUDGE", bizRef, data,
                        PAGE_PARENT_LESSON_CONFIRM));
    }

    // ---------------------------------------------------------------- helpers

    /** 解析 accountNo 后调用下发；deliver 内部吞掉未订阅/未绑定/模板缺失等失败（FR-115）。 */
    private void deliver(long accountId, String eventType, String bizRef,
                         Map<String, String> data, String page) {
        Optional<String> accountNo = audiencePort.findAccountNo(accountId);
        if (accountNo.isEmpty()) {
            log.debug("账号无法解析 accountNo，跳过订阅消息 accountId={} eventType={}", accountId, eventType);
            return;
        }
        notifyService.deliver(new NotifyMessage(accountId, accountNo.get(), eventType, bizRef, data, page));
    }

    private static String text(JsonNode payload, String field) {
        JsonNode node = payload.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asText(null);
        return value == null || value.isBlank() ? null : value;
    }

    /** ISO-8601 时间转北京时间展示；无法解析时原样返回（不影响下发）。 */
    private static String displayTime(String isoValue) {
        if (isoValue == null) {
            return "";
        }
        try {
            return DISPLAY_TIME.format(Instant.parse(isoValue));
        } catch (DateTimeParseException ex) {
            return isoValue;
        }
    }

    private static String abbreviate(String value) {
        return value.length() <= THING_MAX_LENGTH ? value : value.substring(0, THING_MAX_LENGTH);
    }
}
