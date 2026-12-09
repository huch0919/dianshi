package com.dianshi.safety.trip;

import java.time.Duration;
import java.time.Instant;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 行程共享开关用例（002 移动端 T064，FR-117）。
 *
 * <p>写 {@code trip:share:{lessonNo}}（Redis，多实例可见），TTL = 课次结束后 2 小时；
 * 课次已结束超过 2 小时时仍给予 2 小时兜底 TTL，避免开关先于查看失效。</p>
 *
 * <p>路径与响应对齐 Web 端 {@code teacherApi.setTripShare} 既有约定（此前后端 404、
 * 开关永为 false 导致首访打卡被 409 误拒，本用例偿还该缺口）。</p>
 */
@Service
public class TripShareService {

    /** 课次结束后保留时长。 */
    static final Duration AFTER_LESSON_TTL = Duration.ofHours(2);
    /** 课次已结束时的兜底保留时长。 */
    static final Duration FALLBACK_TTL = Duration.ofHours(2);

    private final TripSharePort tripSharePort;
    private final LessonAccessPort lessonAccessPort;

    public TripShareService(TripSharePort tripSharePort, LessonAccessPort lessonAccessPort) {
        this.tripSharePort = tripSharePort;
        this.lessonAccessPort = lessonAccessPort;
    }

    /** 教师开启/关闭本人课次的行程共享。 */
    public ShareResult toggle(String lessonNo, long requesterAccountId, boolean enabled) {
        return toggle(lessonNo, requesterAccountId, enabled, Instant.now());
    }

    /** 同 {@link #toggle(String, long, boolean)}，时间可注入（便于验证 TTL 计算）。 */
    ShareResult toggle(String lessonNo, long requesterAccountId, boolean enabled, Instant now) {
        LessonAccessPort.LessonAccess lesson = lessonAccessPort.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
        if (lesson.teacherAccountId() != requesterAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能操作本人课次的行程共享");
        }
        tripSharePort.setEnabled(lessonNo, enabled, ttlFor(lesson, now));
        return new ShareResult(lessonNo, enabled, null);
    }

    /**
     * TTL：课次结束 + 2h − 当前时间；已过期则取 2h 兜底。
     */
    static Duration ttlFor(LessonAccessPort.LessonAccess lesson, Instant now) {
        Duration remaining = Duration.between(now, lesson.scheduledEnd().plus(AFTER_LESSON_TTL));
        return remaining.isNegative() || remaining.isZero() ? FALLBACK_TTL : remaining;
    }

    /** 开关结果（与 Web 端 setTripShare 响应一致）。 */
    public record ShareResult(String lessonNo, boolean tripShared, Integer etaMinutes) {
    }
}
