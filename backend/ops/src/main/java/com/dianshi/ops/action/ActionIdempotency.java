package com.dianshi.ops.action;

import com.dianshi.common.idempotency.IdempotencyEngine;
import org.springframework.stereotype.Component;

/**
 * 处置动作幂等（T086，FR-040）：键 {@code {targetNo}:{action}:{requestNo}}。
 * <p>
 * 复用 {@link IdempotencyEngine}：同一处置请求重复提交时重放首次结果，
 * 处置逻辑只执行一次，账号状态与降权次数不叠加。
 */
@Component
public class ActionIdempotency {

    private final IdempotencyEngine idempotencyEngine;

    public ActionIdempotency(IdempotencyEngine idempotencyEngine) {
        this.idempotencyEngine = idempotencyEngine;
    }

    /** 幂等键：目标 + 动作 + 请求号。 */
    public String key(String targetNo, String action, String requestNo) {
        return targetNo + ":" + action + ":" + requestNo;
    }

    /**
     * 幂等执行一次处置动作。
     *
     * @param targetNo    处置目标（教师/家长业务编号）
     * @param action      动作（DOWNWEIGHT/FREEZE/REMOVE）
     * @param requestNo   请求号（审批单/操作流水）
     * @param requestHash 请求指纹（参数变化视为不同请求）
     * @param resultType  结果类型
     * @param actionBody  真正执行处置的逻辑
     */
    public <T> T execute(String targetNo, String action, String requestNo, String requestHash,
                         Class<T> resultType, IdempotencyEngine.Action<T> actionBody) throws Throwable {
        return idempotencyEngine.execute(key(targetNo, action, requestNo), "OPS_ACTION",
                requestHash, resultType, actionBody);
    }
}
