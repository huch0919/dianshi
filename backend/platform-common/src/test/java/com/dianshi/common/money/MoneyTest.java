package com.dianshi.common.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void multipliesFeeRateWithHalfUpRoundingToCent() {
        // 1999 分 * 8% = 159.92 分，四舍五入为 160 分
        assertThat(Money.ofCents(1999).multiply(Bps.ofFeeRate(800))).isEqualTo(Money.ofCents(160));
        // 333 分 * 10% = 33.30 分 -> 33 分
        assertThat(Money.ofCents(333).multiply(Bps.ofFeeRate(1000))).isEqualTo(Money.ofCents(33));
        // 335 分 * 10% = 33.50 分 -> 34 分
        assertThat(Money.ofCents(335).multiply(Bps.ofFeeRate(1000))).isEqualTo(Money.ofCents(34));
    }

    @Test
    void keepsCentPrecisionWhenAddingAndSubtracting() {
        Money price = Money.ofCents(19900);
        Money fee = price.multiply(Bps.ofFeeRate(1000));

        assertThat(fee).isEqualTo(Money.ofCents(1990));
        assertThat(price.minus(fee)).isEqualTo(Money.ofCents(17910));
        assertThat(price.plus(fee)).isEqualTo(Money.ofCents(21890));
    }

    @Test
    void rejectsNegativeAmounts() {
        assertThatThrownBy(() -> Money.ofCents(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.ofCents(100).minus(Money.ofCents(101)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void zeroIsNotNegative() {
        assertThat(Money.zero().isZero()).isTrue();
        assertThat(Money.zero().plus(Money.ofCents(1))).isEqualTo(Money.ofCents(1));
    }
}
