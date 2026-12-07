package com.dianshi.safety.app;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

/**
 * 安全动作幂等（T075，plan D4）：打卡与 SOS 的幂等键，以及 SOS 5 分钟内重复触发合并。
 * <ul>
 *   <li>幂等键固定为 {@code {lessonNo}:checkin} 与 {@code {lessonNo}:sos}；</li>
 *   <li>SOS 合并窗口 5 分钟：窗口内再次触发返回 {@link Decision#MERGE}，
 *       调用方只回放首次结果，<b>不再新增求助记录、不再重复通知</b>；</li>
 *   <li>窗口外（含恰好满 5 分钟）允许产生新的求助记录。</li>
 * </ul>
 */
@Component
public class SafetyIdempotency {

    /** SOS 重复触发合并窗口（5 分钟）。 */
    public static final Duration SOS_MERGE_WINDOW = Duration.ofMinutes(5);

    /** 打卡幂等键：同一课次重复打卡只记一次。 */
    public String checkinKey(String lessonNo) {
        return lessonNo + ":checkin";
    }

    /** 求助幂等键：同一课次按窗口合并。 */
    public String sosKey(String lessonNo) {
        return lessonNo + ":sos";
    }

    /**
     * 判定本次 SOS 应新建记录还是合并到已有记录。
     *
     * @param activeSosNo    当前生效中的求助单号（无则 null）
     * @param lastTriggeredAt 最近一次触发时间（无则 null）
     * @param now            本次触发时间
     * @return {@link Decision#MERGE} 表示复用已有记录并跳过通知
     */
    public Decision decide(String activeSosNo, Instant lastTriggeredAt, Instant now) {
        if (activeSosNo == null || lastTriggeredAt == null || now == null) {
            return Decision.CREATE;
        }
        Duration elapsed = Duration.between(lastTriggeredAt, now);
        return elapsed.compareTo(SOS_MERGE_WINDOW) < 0 ? Decision.MERGE : Decision.CREATE;
    }

    /** 幂等判定结果。 */
    public enum Decision {
        /** 新建求助记录并通知家长与运营。 */
        CREATE,
        /** 合并到生效中的记录：不新增记录、不重复通知。 */
        MERGE
    }
}
