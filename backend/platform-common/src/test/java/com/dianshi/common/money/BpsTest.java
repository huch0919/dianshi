package com.dianshi.common.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BpsTest {

    @Test
    void acceptsInclusiveFeeRange() {
        assertThat(Bps.ofFeeRate(800).value()).isEqualTo(800);
        assertThat(Bps.ofFeeRate(1000).value()).isEqualTo(1000);
        assertThat(Bps.ofFeeRate(1200).value()).isEqualTo(1200);
    }

    @Test
    void rejectsBelowMinimum() {
        assertThatThrownBy(() -> Bps.ofFeeRate(799))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("800");
    }

    @Test
    void rejectsAboveMaximum() {
        assertThatThrownBy(() -> Bps.ofFeeRate(1201))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1200");
    }
}
