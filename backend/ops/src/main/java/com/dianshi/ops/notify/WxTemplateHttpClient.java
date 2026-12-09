package com.dianshi.ops.notify;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 微信订阅消息真实实现（002 移动端 T014）：JDK HttpClient，无新增依赖。
 *
 * <p>access_token 与 identity 模块共用同一 Redis 键 {@code wx:acct:token} 与刷新锁
 * {@code wx:acct:token:lock}（data-model §4）——同一小程序 AppID 全局只应有一个 token，
 * 共享键避免两个模块各自刷新互相顶掉。ops 模块按架构约束不得依赖 identity，
 * 故此处仅读缓存、缺失时用同样的配置键自行加锁刷新。</p>
 *
 * <p>仅 {@code dianshi.notify.enabled=true} 时装配；关闭时消费侧跳过下发，
 * 票据保持 PENDING 直至过期，不影响主业务。</p>
 */
@Component
@ConditionalOnProperty(name = "dianshi.notify.enabled", havingValue = "true")
public class WxTemplateHttpClient implements WxTemplateClient {

    private static final Logger log = LoggerFactory.getLogger(WxTemplateHttpClient.class);

    /** 与 identity 的 WechatHttpApiClient / data-model §4 保持同一键名。 */
    static final String TOKEN_KEY = "wx:acct:token";
    static final String TOKEN_LOCK_KEY = "wx:acct:token:lock";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final String appId;
    private final String appSecret;
    private final String apiBase;
    private final HttpClient httpClient;
    private final AtomicReference<String> localToken = new AtomicReference<>();

    public WxTemplateHttpClient(StringRedisTemplate redis,
                                ObjectMapper objectMapper,
                                @Value("${dianshi.wechat.app-id:}") String appId,
                                @Value("${dianshi.wechat.app-secret:}") String appSecret,
                                @Value("${dianshi.wechat.api-base:https://api.weixin.qq.com}") String apiBase) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.appId = appId;
        this.appSecret = appSecret;
        this.apiBase = apiBase;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public boolean send(String openid, String templateId, Map<String, String> data, String page) {
        if (openid == null || openid.isBlank() || templateId == null || templateId.isBlank()) {
            log.warn("订阅消息参数缺失，跳过下发 openid={} templateId={}", openid, templateId);
            return false;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("touser", openid);
        body.put("template_id", templateId);
        if (page != null && !page.isBlank()) {
            body.put("page", page);
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        if (data != null) {
            data.forEach((key, value) -> fields.put(key, Map.of("value", value == null ? "" : value)));
        }
        body.put("data", fields);

        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(apiBase + "/cgi-bin/message/subscribe/send?access_token=" + accessToken()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(response.body());
            int errcode = json.path("errcode").asInt(-1);
            if (errcode == 0) {
                return true;
            }
            log.warn("订阅消息下发被拒 errcode={} errmsg={}", errcode, json.path("errmsg").asText());
            return false;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("订阅消息下发失败 openid={} templateId={}", openid, templateId, ex);
            return false;
        }
    }

    /** 取得 access_token：本地缓存 → Redis 缓存 → 加锁刷新。 */
    private String accessToken() {
        String token = localToken.get();
        if (token != null) {
            return token;
        }
        String cached = redis.opsForValue().get(TOKEN_KEY);
        if (cached != null && !cached.isBlank()) {
            localToken.set(cached);
            return cached;
        }
        Boolean locked = redis.opsForValue().setIfAbsent(TOKEN_LOCK_KEY, "1", Duration.ofSeconds(10));
        if (!Boolean.TRUE.equals(locked)) {
            // 他实例（含 identity）正在刷新：短暂等待后重读缓存
            String afterWait = waitForCache();
            if (afterWait != null) {
                localToken.set(afterWait);
                return afterWait;
            }
            throw new IllegalStateException("微信 access_token 刷新中，请重试");
        }
        try {
            String existing = redis.opsForValue().get(TOKEN_KEY);
            if (existing != null && !existing.isBlank()) {
                localToken.set(existing);
                return existing;
            }
            JsonNode json = getJson(apiBase + "/cgi-bin/token?grant_type=client_credential"
                    + "&appid=" + appId + "&secret=" + appSecret);
            String fresh = json.path("access_token").asText(null);
            if (fresh == null || fresh.isBlank()) {
                throw new IllegalStateException("微信 access_token 获取失败：errcode="
                        + json.path("errcode").asInt() + " errmsg=" + json.path("errmsg").asText());
            }
            long safeTtl = Math.max(60, Math.min(json.path("expires_in").asLong(7200), 7200) - 1200);
            redis.opsForValue().set(TOKEN_KEY, fresh, Duration.ofSeconds(safeTtl));
            localToken.set(fresh);
            return fresh;
        } finally {
            redis.delete(TOKEN_LOCK_KEY);
        }
    }

    private String waitForCache() {
        for (int i = 0; i < 10; i++) {
            try {
                Thread.sleep(200L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
            String value = redis.opsForValue().get(TOKEN_KEY);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private JsonNode getJson(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return objectMapper.readTree(response.body());
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("微信服务不可用：access_token", ex);
        }
    }
}
