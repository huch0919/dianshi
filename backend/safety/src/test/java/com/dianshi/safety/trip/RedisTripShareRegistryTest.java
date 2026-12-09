package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * 002 移动端 T011：行程共享状态 Redis 实现单测（键 / TTL / 关闭删键 / 缺省 TTL）。
 */
@ExtendWith(MockitoExtension.class)
class RedisTripShareRegistryTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RedisTripShareRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new RedisTripShareRegistry(redis);
    }

    @Test
    @DisplayName("开启写入 trip:share:{lessonNo}=1，TTL 按调用方传入")
    void enableWritesKeyWithGivenTtl() {
        when(redis.opsForValue()).thenReturn(valueOperations);

        registry.setEnabled("L001", true, Duration.ofHours(3));

        verify(valueOperations).set(eq("trip:share:L001"), eq("1"), eq(Duration.ofHours(3)));
    }

    @Test
    @DisplayName("TTL 为 null 时使用缺省 26h（覆盖跨天课次）")
    void nullTtlFallsBackToDefault() {
        when(redis.opsForValue()).thenReturn(valueOperations);

        registry.setEnabled("L002", true, null);

        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(eq("trip:share:L002"), eq("1"), ttl.capture());
        assertThat(ttl.getValue()).isEqualTo(Duration.ofHours(26));
    }

    @Test
    @DisplayName("关闭删除键而非写 0（避免残留占用 TTL）")
    void disableDeletesKey() {
        registry.setEnabled("L003", false, Duration.ofHours(1));

        verify(redis).delete("trip:share:L003");
        verify(redis, never()).opsForValue();
    }

    @Test
    @DisplayName("读取：值为 1 视为开启；缺失或异常值视为关闭")
    void isEnabledReadsFlag() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("trip:share:L004")).thenReturn("1");
        when(valueOperations.get("trip:share:L005")).thenReturn(null);
        when(valueOperations.get("trip:share:L006")).thenReturn("0");

        assertThat(registry.isEnabled("L004")).isTrue();
        assertThat(registry.isEnabled("L005")).isFalse();
        assertThat(registry.isEnabled("L006")).isFalse();
    }
}
