package com.booksmith.common.costs;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ClaudePricesTest {

    @Test
    void eachFamilyHasItsPricePerMillionTokens() {
        assertThat(ClaudePrices.usd("claude-haiku-5-5", 1_000_000, 0, 0, 0)).isCloseTo(0.10, within(1e-9));
        assertThat(ClaudePrices.usd("claude-haiku-5-5", 0, 1_000_000, 0, 0)).isCloseTo(0.50, within(1e-9));
        assertThat(ClaudePrices.usd("claude-sonnet-5-5", 1_000_000, 1_000_000, 0, 0)).isCloseTo(12.0, within(1e-9));
        assertThat(ClaudePrices.usd("claude-opus-5-5", 1_000_000, 1_000_000, 0, 0)).isCloseTo(24.0, within(1e-9));
    }

    @Test
    void cacheReadIsATenthAndCacheWriteAQuarterMoreThanInput() {
        assertThat(ClaudePrices.usd("claude-opus-5-5", 0, 0, 1_000_000, 0)).isCloseTo(0.40, within(1e-9));
        assertThat(ClaudePrices.usd("claude-opus-5-5", 0, 0, 0, 1_000_000)).isCloseTo(5.0, within(1e-9));
    }

    @Test
    void anUnknownModelIsPricedLikeSonnetSoTheCostIsNeverZero() {
        assertThat(ClaudePrices.of("modelo-novo")).isEqualTo(new ClaudePrices.Price(2.0, 10.0));
        assertThat(ClaudePrices.of(null)).isEqualTo(new ClaudePrices.Price(2.0, 10.0));
    }
}
