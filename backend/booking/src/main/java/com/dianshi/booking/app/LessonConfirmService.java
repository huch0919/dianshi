package com.dianshi.booking.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.mq.OutboxPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 消课确认应用服务（T057 + T054 booking 半，契约 POST /v1/orders/{orderNo}/lessons/{lessonNo}/confirm，
 * 202「已受理，按 confirmed 结果异步结算」）。
 * <ul>
 *   <li>归属校验：订单 guardian_account_id 必须等于当前账号（FORBIDDEN），课次必须属于该订单
 *       （CONFLICT）；</li>
 *   <li>幂等（T052/T054 验收：重复确认重放首次结果）：idempotencyEngine.execute，键
 *       {@code orderNo:confirm:lessonNo}（scope LESSON），请求指纹为（空）body 的 SHA-256——
 *       同键同参重放同一 LessonView，不重复推进、不重复发事件；</li>
 *   <li>动作：课次 PENDING_CONFIRM → markConfirmed（守卫 + 条件推进，0 行 → CONFLICT
 *       「课次状态不可确认」，已仲裁同样拒绝）；</li>
 *   <li>事件回写：经 OutboxPublisher 发布 LESSON_CONFIRMED（topic lesson-confirmed），载荷
 *       必须携带订单快照 unit_price 与 platform_fee_bps——settlement 不读业务库，只能从
 *       事件取资金口径（T058 结算额 = unit_price − round(unit_price × fee_bps / 10000)）。</li>
 * </ul>
 */
@Service
public class LessonConfirmService {

    private final OrderRepository orderRepository;
    private final LessonRepository lessonRepository;
    private final IdempotencyEngine idempotencyEngine;
    private final OutboxPublisher outboxPublisher;
    private final ObjectMapper objectMapper;

    public LessonConfirmService(OrderRepository orderRepository,
                                LessonRepository lessonRepository,
                                IdempotencyEngine idempotencyEngine,
                                OutboxPublisher outboxPublisher,
                                ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.lessonRepository = lessonRepository;
        this.idempotencyEngine = idempotencyEngine;
        this.outboxPublisher = outboxPublisher;
        this.objectMapper = objectMapper;
    }

    /** 确认消课（结算唯一触发来源）：幂等受理，返回确认后的课次视图。 */
    public LessonView confirm(String orderNo, String lessonNo, String requestBody, long guardianAccountId)
            throws Throwable {
        Order order = requireOwnedOrder(orderNo, guardianAccountId);
        return idempotencyEngine.execute(
                ConfirmIdempotency.confirmKey(orderNo, lessonNo),
                "LESSON",
                sha256(requestBody),
                LessonView.class,
                () -> doConfirm(order, lessonNo));
    }

    /**
     * 订单详情（契约 GET /v1/orders/{orderNo}，OrderView 超集）：consumedLessons =
     * count(CONFIRMED, SETTLED)，pendingArbitrationLessons = count(PENDING_ARBITRATION)，
     * remainingLessons = packageLessons − consumed − arbitrating，lessons 按节次升序。
     */
    public OrderDetailView getOrderDetail(String orderNo, long guardianAccountId) {
        Order order = requireOwnedOrder(orderNo, guardianAccountId);
        int consumed = (int) lessonRepository.countByOrderStatus(orderNo, EnumSet.of(
                LessonStates.CONFIRMED, LessonStates.SETTLED));
        int arbitrating = (int) lessonRepository.countByOrderStatus(orderNo, EnumSet.of(
                LessonStates.PENDING_ARBITRATION));
        List<LessonView> lessons = lessonRepository.listByOrderNo(orderNo).stream()
                .map(LessonConfirmService::viewOf)
                .toList();
        return OrderDetailView.of(order, consumed, arbitrating, lessons);
    }

    // ---------------------------------------------------------------- helpers

    private LessonView doConfirm(Order order, String lessonNo) {
        Lesson lesson = lessonRepository.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
        if (!lesson.orderNo().equals(order.orderNo())) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次不属于该订单：" + lessonNo);
        }
        if (lesson.status() != LessonStates.PENDING_CONFIRM) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次状态不可确认：" + lesson.status());
        }
        if (lessonRepository.markConfirmed(lessonNo, Instant.now()) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次状态不可确认");
        }
        outboxPublisher.publish("LESSON_CONFIRMED", lessonNo, confirmedPayload(order, lessonNo));
        return viewOf(lessonRepository.findByLessonNo(lessonNo).orElseThrow());
    }

    /**
     * LESSON_CONFIRMED 载荷：含订单快照单价与费率（settlement 不读业务库）+ 发生时间。
     * LinkedHashMap 固定键序，载荷可读且重放一致。
     */
    private Map<String, Object> confirmedPayload(Order order, String lessonNo) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "LESSON_CONFIRMED");
        payload.put("orderNo", order.orderNo());
        payload.put("lessonNo", lessonNo);
        payload.put("unitPrice", order.unitPrice());
        payload.put("platformFeeBps", order.platformFeeBps());
        payload.put("occurredAt", Instant.now().toString());
        return payload;
    }

    private Order requireOwnedOrder(String orderNo, long guardianAccountId) {
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "订单不存在：" + orderNo));
        if (order.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人订单");
        }
        return order;
    }

    private static LessonView viewOf(Lesson lesson) {
        return new LessonView(lesson.lessonNo(), lesson.seqNo(), lesson.status().name(),
                lesson.scheduledStart(), lesson.confirmDeadline(),
                lesson.noShowParty(), lesson.noShowAt(), lesson.refundRatioBps());
    }

    /** 请求指纹：confirm 无业务 body（契约无 requestBody），对（可空的）原始 body 取 SHA-256。 */
    private String sha256(String requestBody) {
        try {
            byte[] bytes = (requestBody == null ? "" : requestBody).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("幂等请求指纹计算失败", e);
        }
    }
}
