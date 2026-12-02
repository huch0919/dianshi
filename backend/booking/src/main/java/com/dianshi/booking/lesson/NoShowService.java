package com.dianshi.booking.lesson;

import java.time.Instant;

import com.dianshi.booking.app.TrialService;
import com.dianshi.booking.domain.NoShowParty;
import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.settlement.port.SettlementPort;
import org.springframework.stereotype.Service;

/**
 * 爽约判定与退款比例（T109）：按责任方写入 trial_lesson 的 no_show_party / no_show_at /
 * refund_ratio_bps（M3 补充列），并驱动退款申请。
 * <ul>
 *   <li>教师爽约（judgeTeacherNoShow）：BOOKED/STARTED → NO_SHOW_TEACHER，10000bps 全额退；
 *       该课次不计教师履约，教师补偿/履约扣减逻辑在 M4 结算侧处理；</li>
 *   <li>家长爽约（judgeGuardianNoShow）：→ NO_SHOW_GUARDIAN，5000bps 半额退（剩余 50%
 *       为教师补偿，M4 结算侧处理）；</li>
 *   <li>取消只是爽约判定的另一个入口：cancelByGuardian 委托 TrialService.cancelByGuardian
 *       按「≥开课前 2h → CANCELED+10000 / &lt;2h → NO_SHOW_GUARDIAN+5000」判定比例；</li>
 *   <li>状态推进由仓储 markNoShow 的迁移守卫承担（白名单外抛 40904）。</li>
 * </ul>
 */
@Service
public class NoShowService {

    private final TrialLessonRepository trialLessonRepository;
    private final SettlementPort settlementPort;
    private final TrialService trialService;

    public NoShowService(TrialLessonRepository trialLessonRepository,
                         SettlementPort settlementPort,
                         TrialService trialService) {
        this.trialLessonRepository = trialLessonRepository;
        this.settlementPort = settlementPort;
        this.trialService = trialService;
    }

    /** 教师爽约：NO_SHOW_TEACHER + 全额退款（10000bps）。 */
    public void judgeTeacherNoShow(String trialNo, Instant occurredAt) {
        judge(trialNo, occurredAt, NoShowParty.TEACHER);
    }

    /** 家长爽约：NO_SHOW_GUARDIAN + 半额退款（5000bps，剩余 50% 教师补偿归 M4 结算侧）。 */
    public void judgeGuardianNoShow(String trialNo, Instant occurredAt) {
        judge(trialNo, occurredAt, NoShowParty.GUARDIAN);
    }

    /** 家长取消入口：委托 TrialService.cancelByGuardian 的比例判定（取消只是入口之一）。 */
    public void cancelByGuardian(String trialNo, Instant now) {
        trialService.cancelByGuardian(trialNo, now);
    }

    // ---------------------------------------------------------------- helpers

    private void judge(String trialNo, Instant occurredAt, NoShowParty party) {
        TrialLesson trial = trialLessonRepository.findByTrialNo(trialNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "试课不存在：" + trialNo));
        int ratio = party.refundRatioBps();
        // 状态推进 + no_show 三列落库（BOOKED/STARTED → NO_SHOW_*，白名单外抛 40904）
        trialLessonRepository.markNoShow(trialNo, party, occurredAt, ratio);
        long refundAmount = trial.price() * (long) ratio / 10_000;
        // 教师爽约全额退/家长爽约半额退；该课次不计教师履约，教师补偿逻辑 M4 结算侧处理
        settlementPort.requestTrialRefund(trialNo, refundAmount, "NO_SHOW_" + party.name());
    }
}
