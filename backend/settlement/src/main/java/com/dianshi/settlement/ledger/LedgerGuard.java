package com.dianshi.settlement.ledger;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 台账终态约束守卫（T053，data-model §8）。
 * <ul>
 *   <li>金额恒正（direction 表达进出，amount 不得为 0 或负）；</li>
 *   <li>课次级结算流水必须携带 lesson_no——配合数据库 uk_lesson_entry (lesson_no, entry_type)
 *       实现「一节一课一条结算流水」；</li>
 *   <li>LESSON_SETTLE 只允许 party=TEACHER、direction=1；PLATFORM_FEE 只允许 party=PLATFORM、direction=1；</li>
 *   <li>ESCROW_IN 只允许 party=ESCROW、direction=1（平台账户不得出现托管入账）；</li>
 *   <li>REFUND_OUT 只允许 direction=-1。</li>
 * </ul>
 * uk_idem / uk_lesson_entry 的数据库唯一约束是最终兜底，本守卫在写库前给出可读的 409 语义。
 */
public final class LedgerGuard {

    private LedgerGuard() {
    }

    /** 写入前校验台账条目；不满足终态约束抛 {@code CONFLICT}。 */
    public static void assertEntry(LedgerEntry entry) {
        if (entry == null) {
            throw new BusinessException(ErrorCode.CONFLICT, "台账条目为空");
        }
        if (entry.amount() <= 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "台账金额必须为正：" + entry.amount());
        }
        switch (entry.entryType()) {
            case "LESSON_SETTLE" -> require(entry.lessonNo(), "LESSON_SETTLE 必须携带 lesson_no（一节一课一条结算流水）");
            case "PLATFORM_FEE" -> require(entry.lessonNo(), "PLATFORM_FEE 必须携带 lesson_no");
            case "ESCROW_IN" -> {
                require(entry.lessonNo() == null, "ESCROW_IN 为订单级流水，不得携带 lesson_no");
                if (!"ESCROW".equals(entry.party()) || entry.direction() != 1) {
                    throw new BusinessException(ErrorCode.CONFLICT, "ESCROW_IN 仅允许 party=ESCROW 且 direction=1");
                }
            }
            case "REFUND_OUT" -> {
                if (entry.direction() != -1) {
                    throw new BusinessException(ErrorCode.CONFLICT, "REFUND_OUT 仅允许 direction=-1");
                }
            }
            default -> {
                // ADJUST 等其余类型只受金额与幂等约束
            }
        }
        if ("LESSON_SETTLE".equals(entry.entryType())
                && (!"TEACHER".equals(entry.party()) || entry.direction() != 1)) {
            throw new BusinessException(ErrorCode.CONFLICT, "LESSON_SETTLE 仅允许 party=TEACHER 且 direction=1");
        }
        if ("PLATFORM_FEE".equals(entry.entryType())
                && (!"PLATFORM".equals(entry.party()) || entry.direction() != 1)) {
            throw new BusinessException(ErrorCode.CONFLICT, "PLATFORM_FEE 仅允许 party=PLATFORM 且 direction=1");
        }
    }

    private static void require(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.CONFLICT, message);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new BusinessException(ErrorCode.CONFLICT, message);
        }
    }
}
