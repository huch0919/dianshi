package com.dianshi.safety.trip;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 行程共享状态（内存实现，T080/T083；002 移动端 T011 保留为回退态）。
 * <p>
 * 重启即失、多实例不共享——生产默认走 Redis 实现（{@code dianshi.trip.store=redis}）；
 * 配置 {@code dianshi.trip.store=memory} 可回退到本实现（单测与应急）。
 */
@Component
@ConditionalOnProperty(name = "dianshi.trip.store", havingValue = "memory")
public class TripShareRegistry implements TripSharePort {

    private final Set<String> enabledLessons = ConcurrentHashMap.newKeySet();

    @Override
    public void setEnabled(String lessonNo, boolean enabled, Duration ttl) {
        if (enabled) {
            enabledLessons.add(lessonNo);
        } else {
            enabledLessons.remove(lessonNo);
        }
    }

    @Override
    public boolean isEnabled(String lessonNo) {
        return enabledLessons.contains(lessonNo);
    }
}
