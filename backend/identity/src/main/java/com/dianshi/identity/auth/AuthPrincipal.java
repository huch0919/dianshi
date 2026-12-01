package com.dianshi.identity.auth;

/**
 * 已认证主体，由 JWT 解析产生，贯穿请求链路（拦截器/归属校验/审计）。
 */
public record AuthPrincipal(Long accountId, String accountNo, Role role) {
}
