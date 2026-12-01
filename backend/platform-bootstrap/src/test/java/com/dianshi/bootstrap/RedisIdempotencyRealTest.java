package com.dianshi.bootstrap;

import java.time.Duration;
import java.util.UUID;

import com.dianshi.common.idempotency.RedisIdempotencyStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T004 真 Redis 验收：验证 SETNX 前置去重的真实语义
 * —— 首次占用成功、重复占用失败、锁哈希可见、结果可复用、释放后可重新占用。
 */
@EnabledIfEnvironmentVariable(named = "CI_REDIS_HOST", matches = ".+")
class RedisIdempotencyRealTest {

    private static final String RESULT_PREFIX = "idem:result:";

    @Test
    void setnxLockAndResultReuseWorkOnRealRedis() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(
                System.getenv("CI_REDIS_HOST"),
                Integer.parseInt(env("CI_REDIS_PORT", "6379")));
        config.setDatabase(Integer.parseInt(env("CI_REDIS_DB", "1")));
        config.setPassword(RedisPassword.of(env("CI_REDIS_PASSWORD", "")));

        LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        factory.start();
        try {
            StringRedisTemplate template = new StringRedisTemplate(factory);
            template.afterPropertiesSet();
            RedisIdempotencyStore store = new RedisIdempotencyStore(template);

            String key = "IT-" + UUID.randomUUID();
            String resultRef = "IT-RESULT-" + UUID.randomUUID();
            Duration ttl = Duration.ofSeconds(60);
            try {
                assertThat(store.acquire(key, "hash-A", ttl)).as("首次占用应成功").isTrue();
                assertThat(store.lockHash(key)).isEqualTo("hash-A");
                assertThat(store.acquire(key, "hash-A", ttl)).as("同摘要重复占用应失败").isFalse();
                assertThat(store.acquire(key, "hash-B", ttl)).as("不同摘要重复占用应失败").isFalse();
                assertThat(store.lockHash(key)).as("重复请求不得覆盖首次摘要").isEqualTo("hash-A");

                store.putResult(resultRef, "{\"ok\":true}", ttl);
                assertThat(store.getResult(resultRef)).contains("{\"ok\":true}");

                store.release(key);
                assertThat(store.lockHash(key)).as("释放后锁应消失").isNull();
                assertThat(store.acquire(key, "hash-B", ttl)).as("释放后应可重新占用").isTrue();
            } finally {
                store.release(key);
                template.delete(RESULT_PREFIX + resultRef);
            }
        } finally {
            factory.destroy();
        }
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
