package com.dianshi.ops.action;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 降权/冻结/清退的即时生效（T089，US9 场景 4、FR-041）。
 * <ul>
 *   <li>作为 {@link AccountStatePort} 的适配被 {@link ActionAuditService} 调用：
 *       冻结/清退立即从教师索引移除并触发在途课时包退款；降权降低检索排序权重；</li>
 *   <li>为避免同步调用失败或进程重启导致遗漏，{@link #enforce()} 定时（默认 30 秒，&lt; 1 分钟）
 *       对已生效的冻结/清退处置单再次兜底执行；各端口实现须幂等；</li>
 *   <li>ops 不直连业务库：索引与退款分别经 {@link TeacherSearchAdminPort}、
 *       {@link InFlightRefundPort} 由 catalog/booking 适配。</li>
 * </ul>
 */
@Service
public class AccountActionService implements AccountStatePort {

    private static final Logger log = LoggerFactory.getLogger(AccountActionService.class);

    private final AccountActionRepository repository;
    private final TeacherSearchAdminPort searchPort;
    private final InFlightRefundPort refundPort;

    public AccountActionService(AccountActionRepository repository,
                                TeacherSearchAdminPort searchPort,
                                InFlightRefundPort refundPort) {
        this.repository = repository;
        this.searchPort = searchPort;
        this.refundPort = refundPort;
    }

    @Override
    public void apply(String targetNo, AccountAction.ActionType actionType) {
        switch (actionType) {
            case DOWNWEIGHT -> searchPort.applyDownweight(targetNo);
            case FREEZE, REMOVE -> enforceAccount(targetNo);
        }
    }

    /**
     * 兜底执行：扫描已生效的冻结/清退处置单，重复执行索引移除与退款（幂等）。
     *
     * @return 本次处理的处置单数
     */
    @Scheduled(fixedDelayString = "${dianshi.ops.enforcement-interval-ms:30000}")
    public int enforce() {
        List<AccountAction> active = repository.findActiveEnforcements();
        for (AccountAction action : active) {
            try {
                enforceAccount(action.targetNo());
            } catch (RuntimeException ex) {
                log.warn("处置兜底执行失败（下次重试）actionNo={} targetNo={}",
                        action.actionNo(), action.targetNo(), ex);
            }
        }
        return active.size();
    }

    private void enforceAccount(String teacherNo) {
        searchPort.removeFromIndex(teacherNo);
        int refunding = refundPort.refundUnconsumedPackages(teacherNo);
        log.info("处置生效：教师已从索引移除 teacherNo={} 在途课时包进入退款={}", teacherNo, refunding);
    }
}
