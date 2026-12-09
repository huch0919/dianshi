package com.dianshi.safety.trip;

import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 行程共享状态 Redis 实现（002 移动端 T011，data-model §4）。
 *
 * <p>替换内存 {@code ConcurrentHashMap}：重启不丢失、多实例共享，
 * 使教师端开关与 {@link CheckinService} 首访门禁在集群下判定一致。
 * 键 {@code trip:share:{lessonNo}}，值为 "1"；TTL 由调用方按「课次结束后 2h」传入，
 * 缺省 26h（覆盖跨天课程，避免开关先于课次失效）。</p>
 *
 * <p>{@code dianshi.trip.store} 缺省即启用本实现；设为 {@code memory} 回退旧实现。</p>
 */
@Component
@ConditionalOnProperty(name = "dianshi.trip.store", havingValue = "redis", matchIfMissing = true)
public class RedisTripShareRegistry implements TripSharePort {

    /** 与 data-model §4 约定的键前缀保持一致。 */
    static final String KEY_PREFIX = "trip:share:";

    /** 未显式传 TTL 时的兜底保留时长。 */
    static final Duration DEFAULT_TTL = Duration.ofHours(26);

    private final StringRedisTemplate redis;

    public RedisTripShareRegistry(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void setEnabled(String lessonNo, boolean enabled, Duration ttl) {
        String key = KEY_PREFIX + lessonNo;
        if (enabled) {
            redis.opsForValue().set(key, "1", ttl == null ? DEFAULT_TTL : ttl);
        } else {
            redis.delete(key);
        }
    }

    @Override
    public boolean isEnabled(String lessonNo) {
        return "1".equals(redis.opsForValue().get(KEY_PREFIX + lessonNo));
    }
}
