package com.dianshi.safety.insurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * T082 验收：上门课次创建后存在保单引用；结算单中保费科目与服务费合计不超出
 * {@code platform_fee_bps} 口径。
 */
class PolicyBindingServiceTest {

    private InMemoryPolicyRepository repository;
    private PolicyBindingService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryPolicyRepository();
        service = new PolicyBindingService(repository);
    }

    @Test
    @DisplayName("上门课次绑定保单，重复调用幂等复用同一保单")
    void offlineLessonBindsPolicyIdempotently() {
        Policy first = service.bindForLesson("L001", true, 30000).orElseThrow();
        Policy second = service.bindForLesson("L001", true, 30000).orElseThrow();

        assertThat(first.policyNo()).isNotBlank();
        assertThat(first.premiumFen()).isEqualTo(300); // 30000 × 1%
        assertThat(second.policyNo()).isEqualTo(first.policyNo());
        assertThat(repository.rows).hasSize(1);
    }

    @Test
    @DisplayName("线上课次不绑定保单")
    void onlineLessonNotBound() {
        assertThat(service.bindForLesson("L002", false, 30000)).isEmpty();
        assertThat(repository.rows).isEmpty();
    }

    @Test
    @DisplayName("保费 + 服务费 = 平台服务费，且不超出 platform_fee_bps 口径")
    void chargeWithinPlatformFeeBps() {
        long unitPrice = 30000;
        int platformFeeBps = 1200;

        PolicyBindingService.InsuranceCharge charge = service.computeCharge(unitPrice, platformFeeBps);

        assertThat(charge.premiumFen()).isEqualTo(300);
        assertThat(charge.platformFeeFen()).isEqualTo(3600);
        assertThat(charge.serviceFeeFen()).isEqualTo(3300);
        assertThat(charge.premiumFen() + charge.serviceFeeFen()).isEqualTo(charge.platformFeeFen());
        assertThat(charge.premiumBps() + charge.serviceFeeBps()).isEqualTo(platformFeeBps);
        assertThat(charge.platformFeeFen())
                .isLessThanOrEqualTo(Math.round(unitPrice * platformFeeBps / 10000d));
    }

    @Test
    @DisplayName("平台服务费率低于保费费率 → 拒绝")
    void platformFeeBelowPremiumRejected() {
        assertThatThrownBy(() -> service.computeCharge(30000, PolicyBindingService.PREMIUM_BPS - 1))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    /** 内存保单仓储（测试不依赖数据库）。 */
    private static final class InMemoryPolicyRepository implements PolicyRepository {
        private final List<Policy> rows = new ArrayList<>();
        private long sequence;

        @Override
        public Policy save(Policy policy) {
            Policy stored = new Policy(++sequence, policy.policyNo(), policy.lessonNo(),
                    policy.premiumFen(), policy.status());
            rows.add(stored);
            return stored;
        }

        @Override
        public Optional<Policy> findByLessonNo(String lessonNo) {
            return rows.stream().filter(p -> p.lessonNo().equals(lessonNo)).findFirst();
        }
    }
}
