package com.dianshi.reputation.weight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.reputation.domain.Review;

/**
 * 防刷权重规则专项测试（T069，验收：
 * {@code mvn -pl reputation test -Dtest=ReviewWeightPolicyTest} 覆盖三类降权分支；
 * 关联交易权重 2000 bps）。
 */
class ReviewWeightPolicyTest {

    private ReviewRiskSignalProvider signals;
    private ReviewWeightPolicy policy;

    @BeforeEach
    void setUp() {
        signals = mock(ReviewRiskSignalProvider.class);
        policy = new ReviewWeightPolicy(signals);
    }

    @Test
    @DisplayName("分支一：无履约历史（课次未消课）权重 0 bps")
    void noFulfillmentWeightsZero() {
        when(signals.hasFulfilledLesson(anyString())).thenReturn(false);

        ReviewWeightPolicy.WeightDecision decision =
                policy.evaluate("L001", Review.ReviewerRole.GUARDIAN, 42L, 777L);

        assertThat(decision.weightBps()).isEqualTo(0);
        assertThat(decision.reason()).isEqualTo("NO_FULFILLMENT");
    }

    @Test
    @DisplayName("分支二：关系链互评权重 2000 bps（risk A5 验收值）")
    void relatedPartyWeights2000Bps() {
        when(signals.hasFulfilledLesson(anyString())).thenReturn(true);
        when(signals.isRelatedParty(anyLong(), anyLong())).thenReturn(true);
        when(signals.sharesDevice(anyLong(), anyLong())).thenReturn(false);

        ReviewWeightPolicy.WeightDecision decision =
                policy.evaluate("L002", Review.ReviewerRole.GUARDIAN, 42L, 777L);

        assertThat(decision.weightBps()).isEqualTo(2000);
        assertThat(decision.reason()).isEqualTo("RELATED_PARTY");
    }

    @Test
    @DisplayName("分支三：同设备指纹权重 2000 bps")
    void sameDeviceWeights2000Bps() {
        when(signals.hasFulfilledLesson(anyString())).thenReturn(true);
        when(signals.isRelatedParty(anyLong(), anyLong())).thenReturn(false);
        when(signals.sharesDevice(anyLong(), anyLong())).thenReturn(true);

        ReviewWeightPolicy.WeightDecision decision =
                policy.evaluate("L003", Review.ReviewerRole.STUDENT, 43L, 777L);

        assertThat(decision.weightBps()).isEqualTo(2000);
        assertThat(decision.reason()).isEqualTo("SAME_DEVICE");
    }

    @Test
    @DisplayName("三类均未命中保持默认 10000 bps 且无原因码")
    void normalReviewKeepsFullWeight() {
        when(signals.hasFulfilledLesson(anyString())).thenReturn(true);
        when(signals.isRelatedParty(anyLong(), anyLong())).thenReturn(false);
        when(signals.sharesDevice(anyLong(), anyLong())).thenReturn(false);

        ReviewWeightPolicy.WeightDecision decision =
                policy.evaluate("L004", Review.ReviewerRole.TEACHER, 44L, 888L);

        assertThat(decision.weightBps()).isEqualTo(10000);
        assertThat(decision.reason()).isNull();
        assertThat(decision.reasonOrNull()).isEmpty();
    }

    @Test
    @DisplayName("判定优先级：NO_FULFILLMENT > RELATED_PARTY > SAME_DEVICE")
    void priorityOrderNoFulfillmentFirst() {
        // 三分支同时命中：取 NO_FULFILLMENT（权重最低者优先）
        when(signals.hasFulfilledLesson(anyString())).thenReturn(false);
        when(signals.isRelatedParty(anyLong(), anyLong())).thenReturn(true);
        when(signals.sharesDevice(anyLong(), anyLong())).thenReturn(true);

        ReviewWeightPolicy.WeightDecision decision =
                policy.evaluate("L005", Review.ReviewerRole.GUARDIAN, 42L, 777L);

        assertThat(decision.weightBps()).isEqualTo(0);
        assertThat(decision.reason()).isEqualTo("NO_FULFILLMENT");
    }

    @Test
    @DisplayName("原因码枚举权重映射与描述非空")
    void reasonCodeMetadata() {
        assertThat(ReviewWeightReason.RELATED_PARTY.weightBps()).isEqualTo(2000);
        assertThat(ReviewWeightReason.SAME_DEVICE.weightBps()).isEqualTo(2000);
        assertThat(ReviewWeightReason.NO_FULFILLMENT.weightBps()).isEqualTo(0);
        for (ReviewWeightReason reason : ReviewWeightReason.values()) {
            assertThat(reason.description()).isNotBlank();
        }
    }
}
