package com.dianshi.common.error;

/**
 * 平台统一错误码。code 为业务码，httpStatus 为对外 HTTP 状态。
 */
public enum ErrorCode {

    OK(0, 200, "OK"),
    BAD_REQUEST(40000, 400, "请求参数不合法"),
    UNAUTHORIZED(40100, 401, "未认证或登录已过期"),
    FORBIDDEN(40300, 403, "无权访问该资源"),
    NOT_FOUND(40400, 404, "资源不存在"),
    CONFLICT(40900, 409, "资源状态冲突"),
    IDEM_CONFLICT(40901, 409, "幂等键与首次请求参数不一致"),
    IDEM_IN_PROGRESS(40902, 409, "相同幂等键的请求正在处理中"),
    IDEM_RESULT_UNAVAILABLE(40903, 409, "首次结果已过期，无法重放"),
    ILLEGAL_STATE_TRANSITION(40904, 409, "非法的状态迁移"),
    MINOR_CONSENT_REQUIRED(42200, 422, "缺少监护人同意"),
    // 契约 POST /v1/matches 仅声明 409（InsufficientTeachers），故 HTTP 状态取 409
    INSUFFICIENT_TEACHERS(42201, 409, "可用教师不足"),
    // 42202 曾用于「学科类培训不支持受理」（已废弃：平台定位含 K12 学科与非学科，不再拦截），
    // 该号段永久保留、不得重新分配，避免历史日志与客户端把旧码误读成新含义。
    // T106：积分兑换权益类型仅限白名单三值（不可兑换现金/抵扣课时费）
    CREDIT_ITEM_NOT_ALLOWED(42203, 422, "积分兑换权益类型不在白名单"),
    CREDIT_INSUFFICIENT(40905, 409, "可用积分不足"),
    CREDIT_ITEM_ACTIVE(40906, 409, "同类权益生效期内已兑换"),
    // 002 移动端 R1 闸门：微信支付入托管通道关闭/未配置时返回 503
    SERVICE_UNAVAILABLE(50300, 503, "服务暂不可用"),
    INTERNAL_ERROR(50000, 500, "服务内部错误");

    private final int code;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int code, int httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
