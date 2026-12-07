package com.dianshi.ops.action;

/**
 * 处置动作对账号状态的影响端口（T087/T089）：由 catalog/identity 域适配实现。
 */
public interface AccountStatePort {

    /** 执行降权/冻结/清退（同一账号状态机由各域负责）。 */
    void apply(String targetNo, AccountAction.ActionType actionType);
}
