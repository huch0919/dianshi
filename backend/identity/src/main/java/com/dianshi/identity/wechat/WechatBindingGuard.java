package com.dianshi.identity.wechat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.DetailBusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.auth.Account;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 微信绑定规则守卫（002 移动端 T020）：唯一性、换绑、留痕。
 *
 * <ul>
 *   <li>一个 openid 同时只允许一条 ACTIVE 绑定（uk_openid 兜底，并发插入转幂等/冲突）；</li>
 *   <li>换绑 = 旧记录 UNBOUND + 新记录 ACTIVE，同事务，保留历史不物理删除；</li>
 *   <li>所有绑定/解绑写 {@code audit_log}（action=WECHAT_BIND / WECHAT_UNBIND）。</li>
 * </ul>
 */
@Component
public class WechatBindingGuard {

    public static final String ACTION_BIND = "WECHAT_BIND";
    public static final String ACTION_UNBIND = "WECHAT_UNBIND";

    private final WechatBindingRepository bindingRepository;
    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public WechatBindingGuard(WechatBindingRepository bindingRepository,
                              AuditLogWriter auditLogWriter,
                              ObjectMapper objectMapper) {
        this.bindingRepository = bindingRepository;
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /**
     * 建立一条 ACTIVE 绑定并留痕；并发下 uk_openid 冲突时回读既有 ACTIVE 绑定（幂等成功）。
     */
    @Transactional
    public WechatBindingRecord bind(String openid, String unionid, Account account,
                                    String personRef, String phoneHash) {
        WechatBindingRecord record = new WechatBindingRecord(
                null, nextBindingNo(), openid, unionid, account.id(), account.role().name(),
                personRef, phoneHash, WechatBindingRecord.STATUS_ACTIVE, Instant.now(),
                null, null, null, 0);
        long id;
        try {
            id = bindingRepository.insert(record);
        } catch (DuplicateKeyException ex) {
            return bindingRepository.findActiveByOpenid(openid).orElseThrow(() -> new BusinessException(
                    ErrorCode.CONFLICT, "该微信绑定状态已变更，请刷新后重试"));
        }
        audit(account.id(), account.role().name(), ACTION_BIND, record.bindingNo(),
                null, Map.of("role", account.role().name(), "status", WechatBindingRecord.STATUS_ACTIVE));
        return new WechatBindingRecord(id, record.bindingNo(), record.openid(), record.unionid(),
                record.accountId(), record.role(), record.phoneRef(), record.phoneHash(), record.status(),
                record.boundAt(), null, record.boundAt(), record.boundAt(), 0);
    }

    /**
     * 解绑当前账号的 ACTIVE 绑定（保留历史），返回解绑时间；无绑定抛 404。
     */
    @Transactional
    public Instant unbind(long accountId, String role) {
        WechatBindingRecord binding = bindingRepository.findActiveByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "当前账号无微信绑定"));
        if (bindingRepository.markUnbound(binding.id()) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "绑定状态已变更，请刷新后重试");
        }
        Instant unboundAt = Instant.now();
        audit(accountId, role, ACTION_UNBIND, binding.bindingNo(),
                Map.of("status", WechatBindingRecord.STATUS_ACTIVE),
                Map.of("status", WechatBindingRecord.STATUS_UNBOUND));
        return unboundAt;
    }

    private void audit(long accountId, String role, String action, String targetNo,
                       Map<String, Object> before, Map<String, Object> after) {
        auditLogWriter.append(accountId, role, action, targetNo, toJson(before), toJson(after), null);
    }

    private String toJson(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(new LinkedHashMap<>(value));
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "审计内容序列化失败", ex);
        }
    }

    private static String nextBindingNo() {
        return "WB" + System.currentTimeMillis()
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10_000));
    }

    /** 绑定冲突（409，平铺 reason 供客户端分流，契约 BindConflict）。 */
    public static DetailBusinessException conflict(String reason, String message) {
        return DetailBusinessException.of(ErrorCode.CONFLICT, reason + ": " + message, Map.of("reason", reason));
    }
}
