package com.dianshi.safety.insurance;

import java.util.Optional;

import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 保险绑定（T082，FR-019、plan「待定参数·保险」）。
 * <ul>
 *   <li>上门课次（{@code offline=true}）创建后自动绑定保单，重复调用幂等复用同一保单；</li>
 *   <li>保费从平台服务费内列支（默认 100 bps = 1%），不额外向家长收费；</li>
 *   <li>{@link #computeCharge} 保证「保费 + 服务费 = 平台服务费 ≤ platform_fee_bps 口径」。</li>
 * </ul>
 */
@Service
public class PolicyBindingService {

    /** 保费占单价基点（1%），从平台服务费内列支。 */
    public static final int PREMIUM_BPS = 100;

    private final PolicyRepository repository;

    public PolicyBindingService(PolicyRepository repository) {
        this.repository = repository;
    }

    /**
     * 上门课次自动绑定保单。
     *
     * @param lessonNo     课次业务编号
     * @param offline      是否线下上门课
     * @param unitPriceFen 单节课时价（分）
     * @return 线上课返回 empty；线下课返回已绑定保单（重复调用复用）
     */
    public Optional<Policy> bindForLesson(String lessonNo, boolean offline, long unitPriceFen) {
        if (!offline) {
            return Optional.empty();
        }
        Optional<Policy> existing = repository.findByLessonNo(lessonNo);
        if (existing.isPresent()) {
            return existing;
        }
        long premium = premiumFen(unitPriceFen);
        return Optional.of(repository.save(new Policy(null, JdbcPolicyRepository.nextPolicyNo(),
                lessonNo, premium, Policy.Status.BOUND)));
    }

    /**
     * 结算口径拆分：平台服务费内拆出保费与服务费，合计不超过 {@code platformFeeBps}。
     *
     * @param unitPriceFen   单节课时价（分）
     * @param platformFeeBps 平台服务费率（800–1200）
     * @return 保费 / 服务费 / 合计与对应 bps
     */
    public InsuranceCharge computeCharge(long unitPriceFen, int platformFeeBps) {
        if (unitPriceFen < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "课时单价不能为负");
        }
        if (platformFeeBps < PREMIUM_BPS) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "平台服务费率低于保费费率：" + platformFeeBps + " < " + PREMIUM_BPS);
        }
        long platformFee = Math.round(unitPriceFen * platformFeeBps / 10000d);
        long premium = premiumFen(unitPriceFen);
        long serviceFee = platformFee - premium;
        return new InsuranceCharge(premium, serviceFee, platformFee,
                PREMIUM_BPS, platformFeeBps - PREMIUM_BPS);
    }

    private static long premiumFen(long unitPriceFen) {
        return Math.round(unitPriceFen * PREMIUM_BPS / 10000d);
    }

    /**
     * 保费与服务费拆分结果。
     *
     * @param premiumFen     保费（分）
     * @param serviceFeeFen  服务费（分）
     * @param platformFeeFen 平台服务费合计（分，= 保费 + 服务费）
     * @param premiumBps     保费费率
     * @param serviceFeeBps  服务费费率
     */
    public record InsuranceCharge(long premiumFen, long serviceFeeFen, long platformFeeFen,
                                  int premiumBps, int serviceFeeBps) {
    }
}
