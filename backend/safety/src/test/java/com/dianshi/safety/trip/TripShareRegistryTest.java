package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 002 移动端 T011：行程共享内存实现（{@code dianshi.trip.store=memory} 回退态）单测。
 */
class TripShareRegistryTest {

    @Test
    @DisplayName("开启后可见，关闭后不可见（回退实现与 Redis 语义一致）")
    void enableAndDisable() {
        TripSharePort registry = new TripShareRegistry();

        assertThat(registry.isEnabled("L010")).isFalse();

        registry.setEnabled("L010", true, Duration.ofHours(2));
        assertThat(registry.isEnabled("L010")).isTrue();

        registry.setEnabled("L010", false, Duration.ofHours(2));
        assertThat(registry.isEnabled("L010")).isFalse();
    }

    @Test
    @DisplayName("课次之间互不影响")
    void lessonsAreIsolated() {
        TripSharePort registry = new TripShareRegistry();

        registry.setEnabled("L011", true, null);

        assertThat(registry.isEnabled("L011")).isTrue();
        assertThat(registry.isEnabled("L012")).isFalse();
    }
}
