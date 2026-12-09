package com.dianshi.identity.wechat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 微信服务端 API 真实实现（T009）：JDK HttpClient，无新增依赖。
 *
 * <p>access_token 缓存于 Redis 键 {@code wx:acct:token}（TTL 取 {@code dianshi.wechat.access-token-ttl-seconds}），
 * 刷新用分布式锁 {@code wx:acct:token:lock} 保证单点刷新，避免多实例互相顶掉（data-model §4）。
 * 本进程内再叠一层 AtomicReference 短缓存，减少 Redis 往返。</p>
 *
 * <p>仅在配置了非空 AppID 时注册（{@code dianshi.wechat.app-id}）；否则不装配，
 * 微信登录端点在服务层给出「微信渠道未启用」错误，不影响既有部署启动。</p>
 */
@Component
@ConditionalOnExpression("'${dianshi.wechat.app-id:}'.length() > 0")
public class WechatHttpApiClient implements WechatApiClient {

    private static final Logger log = LoggerFactory.getLogger(WechatHttpApiClient.class);

    /** 与 data-model §4 约定的键名保持一致。 */
    static final String TOKEN_KEY = "wx:acct:token";
    static final String TOKEN_LOCK_KEY = "wx:acct:token:lock";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final WechatProperties properties;
    private final StringRedisTemplate redis;
    private final AtomicReference<String> localToken = new AtomicReference<>();

    public WechatHttpApiClient(WechatProperties properties,
                               StringRedisTemplate redis,
                               ObjectMapper objectMapper) {
        this.properties = properties;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @Override
    public WxSession code2Session(String code) {
        String url = properties.getApiBase() + "/sns/jscode2session?appid=" + properties.getAppId()
                + "&secret=" + properties.getAppSecret()
                + "&js_code=" + code
                + "&grant_type=authorization_code";
        JsonNode json = getJson(url, "code2Session");
        String openid = json.path("openid").asText(null);
        if (openid == null || openid.isBlank()) {
            log.warn("code2Session 失败 errcode={} errmsg={}",
                    json.path("errcode").asInt(), json.path("errmsg").asText());
            throw new BusinessException(ErrorCode.BAD_REQUEST, "微信登录凭证无效，请重试");
        }
        return new WxSession(openid,
                json.path("session_key").asText(null),
                json.path("unionid").asText(null));
    }

    @Override
    public String getPhoneNumber(String phoneCode) {
        String url = properties.getApiBase() + "/wxa/business/getuserphonenumber?access_token=" + accessToken();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(java.util.Map.of("code", phoneCode)),
                            StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(response.body());
            String phone = json.path("phone_info").path("purePhoneNumber").asText(null);
            if (phone == null || phone.isBlank()) {
                log.warn("getPhoneNumber 失败 errcode={} errmsg={}",
                        json.path("errcode").asInt(), json.path("errmsg").asText());
                throw new BusinessException(ErrorCode.BAD_REQUEST, "手机号获取失败，请重试");
            }
            return phone;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "微信手机号服务不可用", ex);
        }
    }

    /** 取得 access_token：本地缓存 → Redis 缓存 → 加锁刷新。 */
    String accessToken() {
        String token = localToken.get();
        if (token != null) {
            return token;
        }
        String cached = redis.opsForValue().get(TOKEN_KEY);
        if (cached != null && !cached.isBlank()) {
            localToken.set(cached);
            return cached;
        }
        return refreshWithLock();
    }

    private String refreshWithLock() {
        Boolean locked = redis.opsForValue().setIfAbsent(TOKEN_LOCK_KEY, "1", Duration.ofSeconds(10));
        if (!Boolean.TRUE.equals(locked)) {
            // 他实例正在刷新：短暂等待后重读缓存
            String afterWait = waitForCache();
            if (afterWait != null) {
                localToken.set(afterWait);
                return afterWait;
            }
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "微信 access_token 刷新中，请重试");
        }
        try {
            // 锁内二次检查缓存（避免刚被顶掉）
            String existing = redis.opsForValue().get(TOKEN_KEY);
            if (existing != null && !existing.isBlank()) {
                localToken.set(existing);
                return existing;
            }
            String url = properties.getApiBase() + "/cgi-bin/token?grant_type=client_credential"
                    + "&appid=" + properties.getAppId()
                    + "&secret=" + properties.getAppSecret();
            JsonNode json = getJson(url, "accessToken");
            String token = json.path("access_token").asText(null);
            if (token == null || token.isBlank()) {
                log.warn("获取 access_token 失败 errcode={} errmsg={}",
                        json.path("errcode").asInt(), json.path("errmsg").asText());
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "微信 access_token 获取失败");
            }
            long ttl = json.path("expires_in").asLong(properties.getAccessTokenTtlSeconds());
            long safeTtl = Math.max(60, Math.min(ttl, properties.getAccessTokenTtlSeconds()));
            redis.opsForValue().set(TOKEN_KEY, token, Duration.ofSeconds(safeTtl));
            localToken.set(token);
            return token;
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

    private JsonNode getJson(String url, String scene) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return objectMapper.readTree(response.body());
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "微信服务不可用：" + scene, ex);
        }
    }
}
