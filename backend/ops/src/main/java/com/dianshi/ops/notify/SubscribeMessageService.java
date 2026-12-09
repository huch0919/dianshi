package com.dianshi.ops.notify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.Idempotent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 订阅消息用例（002 移动端 T054，FR-114/FR-115/FR-116）。
 *
 * <ul>
 *   <li>登记：按 {@code event_type} 从配置解析模板 ID（客户端 MUST NOT 传），写 PENDING 票据；</li>
 *   <li>下发：Redis SETNX 前置去重 → 取 PENDING 票据 → 微信下发 → 条件更新核销（0 行即已消费）；</li>
 *   <li>失败只记 FAILED 与日志，<b>绝不回滚或阻塞业务状态推进</b>（FR-115/AC3）；</li>
 *   <li>7 天未下发置 EXPIRED；未订阅/未绑定微信均静默跳过，不报错。</li>
 * </ul>
 */
@Service
public class SubscribeMessageService {

    private static final Logger log = LoggerFactory.getLogger(SubscribeMessageService.class);

    /** 票据有效期（data-model §3「7 天，可配」）。 */
    static final Duration GRANT_TTL = Duration.ofDays(7);
    private static final int MAX_LIST = 100;

    private final SubscribeGrantRepository repository;
    private final NotifyProperties properties;
    private final ObjectProvider<WxTemplateClient> wxTemplateClientProvider;
    private final NotifyAudiencePort audiencePort;

    public SubscribeMessageService(SubscribeGrantRepository repository,
                                   NotifyProperties properties,
                                   ObjectProvider<WxTemplateClient> wxTemplateClientProvider,
                                   NotifyAudiencePort audiencePort) {
        this.repository = repository;
        this.properties = properties;
        this.wxTemplateClientProvider = wxTemplateClientProvider;
        this.audiencePort = audiencePort;
    }

    /**
     * 登记一次性订阅票据（用户在客户端完成 {@code wx.requestSubscribeMessage} 授权后调用）。
     * 同 (接收人, 事件类型, 业务引用) 已存在票据时返回 409（uk_dedupe 兜底 FR-116）。
     */
    @Idempotent(scope = Idempotent.Scope.ACCOUNT)
    public SubscribeGrantRecord register(long receiverAccountId, String eventType, String bizRef) {
        String type = requireEventType(eventType);
        String templateId = properties.templateId(type);
        if (templateId == null || templateId.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该事件类型未配置订阅模板，暂不可订阅：" + type);
        }
        try {
            return repository.insert(receiverAccountId, type, templateId, bizRef);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.CONFLICT, "该事件已登记订阅票据，无需重复订阅");
        }
    }

    /** 本人票据与下发记录（应用内兜底查看，FR-115）。 */
    public List<SubscribeGrantRecord> list(long receiverAccountId, String eventType) {
        List<SubscribeGrantRecord> all = repository.listByReceiver(receiverAccountId, MAX_LIST);
        if (eventType == null || eventType.isBlank()) {
            return all;
        }
        return all.stream().filter(grant -> grant.eventType().equals(eventType)).toList();
    }

    /**
     * 下发一条订阅消息。<b>任何失败都不抛异常</b>（FR-115/AC3）。
     *
     * @return true 表示本次确实完成一次下发
     */
    public boolean deliver(NotifyMessage message) {
        if (!properties.isEnabled()) {
            log.debug("订阅消息总开关关闭，跳过 eventType={}", message.eventType());
            return false;
        }
        String type = message.eventType();
        if (!NotifyProperties.EVENT_TYPES.contains(type)) {
            log.warn("未知订阅事件类型，跳过：{}", type);
            return false;
        }
        // 前置去重：同一接收人 + 事件 + 业务引用 24h 内只发一次（快于查库）
        if (!repository.tryAcquireDedupe(type, message.accountNo(), message.bizRef())) {
            return false;
        }
        Optional<SubscribeGrantRecord> pending = repository.findPending(
                message.receiverAccountId(), type, message.bizRef());
        if (pending.isEmpty()) {
            // 未订阅属正常：消息是增强通道而非唯一通道（FR-115）
            return false;
        }
        SubscribeGrantRecord grant = pending.get();
        Optional<String> openid = audiencePort.findOpenidByAccountId(message.receiverAccountId());
        if (openid.isEmpty()) {
            log.info("接收人未绑定微信，跳过订阅消息 accountId={}", message.receiverAccountId());
            return false;
        }
        boolean sent;
        try {
            WxTemplateClient client = wxTemplateClientProvider.getIfAvailable();
            if (client == null) {
                log.info("微信模板消息客户端未装配（notify.enabled=false），跳过下发");
                return false;
            }
            sent = client.send(openid.get(), grant.templateId(), message.data(), message.page());
        } catch (RuntimeException ex) {
            // 微信客户端实现自身已吞网络异常，这里兜底防御：失败也不能影响业务调用方
            log.warn("订阅消息下发异常 eventType={} grantNo={}", type, grant.grantNo(), ex);
            repository.markFailed(grant.id(), ex.getMessage());
            return false;
        }
        if (sent) {
            if (!repository.markSent(grant.id(), Instant.now())) {
                log.warn("票据核销 0 行（已被消费/过期）grantNo={}", grant.grantNo());
                return false;
            }
            return true;
        }
        repository.markFailed(grant.id(), "微信返回失败");
        return false;
    }

    /** 过期票据置 EXPIRED（默认 7 天），返回影响行数。 */
    public int expireStale() {
        return repository.expirePending(Instant.now().minus(GRANT_TTL));
    }

    private String requireEventType(String eventType) {
        if (eventType == null || !NotifyProperties.EVENT_TYPES.contains(eventType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "eventType 必须为 " + NotifyProperties.EVENT_TYPES);
        }
        return eventType;
    }

    /**
     * 下发请求。
     *
     * @param receiverAccountId 接收人账号
     * @param accountNo         账号编号（用于 Redis 去重键）
     * @param eventType         事件类型白名单
     * @param bizRef            业务引用（lessonNo/orderNo，可空）
     * @param data              模板字段数据（服务端组装）
     * @param page              点击跳转页面（可空）
     */
    public record NotifyMessage(long receiverAccountId, String accountNo, String eventType,
                                String bizRef, Map<String, String> data, String page) {
    }
}
