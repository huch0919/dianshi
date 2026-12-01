package com.dianshi.common.audit;

/**
 * 当前操作人上下文。由鉴权拦截器写入，未登录的内部任务回退为 system。
 */
public final class AuditContext {

    private static final ThreadLocal<Actor> HOLDER = new ThreadLocal<>();

    private AuditContext() {
    }

    public static void set(Long accountId, String role) {
        HOLDER.set(new Actor(accountId, role));
    }

    public static Long actorAccountId() {
        Actor actor = HOLDER.get();
        return actor == null ? null : actor.accountId();
    }

    public static String actorRole() {
        Actor actor = HOLDER.get();
        return actor == null ? "SYSTEM" : actor.role();
    }

    public static void clear() {
        HOLDER.remove();
    }

    private record Actor(Long accountId, String role) {
    }
}
