package com.dianshi.booking.app;

/**
 * 消课确认幂等键约定（T054，plan D4）。
 * <p>
 * 键格式 {@code {orderNo}:confirm:{lessonNo}}：同一订单同一课次重复确认（含并发与 MQ 重投）
 * 由 {@code idempotency_record.uk_idem} 与 IdempotencyEngine 首次结果重放兜底，
 * 保证只推进一次状态、只发一条 LESSON_CONFIRMED 事件。
 */
public final class ConfirmIdempotency {

    private ConfirmIdempotency() {
    }

    /** 消课确认幂等键。 */
    public static String confirmKey(String orderNo, String lessonNo) {
        return orderNo + ":confirm:" + lessonNo;
    }
}
