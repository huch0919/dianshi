package com.dianshi.booking.app;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 换师与原因脱敏回流教师（T094，US7 / FR-028 / FR-029）：
 * <ul>
 *   <li>家长发起换师：校验订单归属，触发未消课部分退款（与 T061 同一条退款口径），
 *       记录退款金额与待仲裁金额；</li>
 *   <li>同一课时包（订单）的换师次数累计；</li>
 *   <li>教师端仅见原因码与脱敏描述，不返回家长/学生任何身份信息。</li>
 * </ul>
 */
@Service
public class SwitchTeacherService {

    /** 契约 switchTeacher.reasonCode 五类原因。 */
    public static final Map<String, String> REASON_TEXTS = Map.of(
            "PACE_SLOW", "教学节奏与预期不符",
            "SCHEDULE_UNSTABLE", "上课时间不稳定",
            "STYLE_MISMATCH", "教学风格不匹配",
            "EFFECT", "学习效果未达预期",
            "OTHER", "其他原因");
    private static final Set<String> REASON_CODES = REASON_TEXTS.keySet();
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final OrderRepository orderRepository;
    private final LessonRepository lessonRepository;
    private final OrderRefundService orderRefundService;
    private final TeacherSwitchRepository switchRepository;

    public SwitchTeacherService(OrderRepository orderRepository,
                                LessonRepository lessonRepository,
                                OrderRefundService orderRefundService,
                                TeacherSwitchRepository switchRepository) {
        this.orderRepository = orderRepository;
        this.lessonRepository = lessonRepository;
        this.orderRefundService = orderRefundService;
        this.switchRepository = switchRepository;
    }

    /**
     * 家长发起换师。
     *
     * @param orderNo          订单编号
     * @param reasonCode       换师原因码
     * @param guardianAccountId 当前家长账号
     * @return 换师结果（退款金额 + 待仲裁金额）
     */
    public SwitchResult switchTeacher(String orderNo, String reasonCode, long guardianAccountId) {
        if (reasonCode == null || !REASON_CODES.contains(reasonCode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "换师原因不合法：" + reasonCode);
        }
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "订单不存在：" + orderNo));
        if (order.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人订单");
        }
        RefundView refund = orderRefundService.requestRefund(orderNo, "SWITCH_TEACHER", guardianAccountId);
        long pendingArbitration = pendingArbitrationAmount(order);

        TeacherSwitch record = switchRepository.save(new TeacherSwitch(
                nextSwitchNo(), orderNo, order.teacherId(), reasonCode, refund.amount(),
                pendingArbitration, Instant.now()));
        return new SwitchResult(record.switchNo(), refund.amount(), pendingArbitration,
                switchRepository.countByOrderNo(orderNo));
    }

    /** 教师端换师通知：仅原因码与脱敏描述，不含家长/学生身份。 */
    public List<SwitchNotice> listForTeacher(long teacherId) {
        return switchRepository.listByTeacherId(teacherId).stream()
                .map(record -> new SwitchNotice(record.switchNo(), record.reasonCode(),
                        REASON_TEXTS.getOrDefault(record.reasonCode(), "其他原因"),
                        record.createdAt()))
                .toList();
    }

    private long pendingArbitrationAmount(Order order) {
        long arbitrating = lessonRepository.countByOrderStatus(order.orderNo(),
                EnumSet.of(LessonStates.PENDING_ARBITRATION));
        return arbitrating * order.unitPrice();
    }

    private static String nextSwitchNo() {
        return "SW" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }

    /**
     * 换师结果（契约 SwitchResult）。
     *
     * @param switchNo                 换师单号
     * @param refundableAmount         未消课可退金额（分）
     * @param pendingArbitrationAmount 待仲裁金额（分）
     * @param switchCount              同一课时包累计换师次数
     */
    public record SwitchResult(String switchNo, long refundableAmount,
                               long pendingArbitrationAmount, long switchCount) {
    }

    /**
     * 教师端换师通知（脱敏）。
     *
     * @param switchNo   换师单号
     * @param reasonCode 原因码
     * @param reasonText 脱敏描述
     * @param createdAt  发生时间
     */
    public record SwitchNotice(String switchNo, String reasonCode, String reasonText, Instant createdAt) {
    }
}
