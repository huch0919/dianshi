package com.dianshi.common.idempotency;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标注需要幂等保护的用例方法。请求必须携带 Idempotency-Key 头，
 * 幂等键由 scope + key 组成（对应 data-model.idempotency_record.idem_key）。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Idempotent {

    Scope scope();

    enum Scope {
        ORDER,
        LESSON,
        SETTLE,
        REFUND,
        /** 账号维度的写操作（002 移动端：微信绑定/解绑，避免重复开通账号）。 */
        ACCOUNT
    }
}
