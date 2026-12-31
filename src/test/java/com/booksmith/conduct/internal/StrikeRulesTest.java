package com.booksmith.conduct.internal;

import com.booksmith.common.conduct.ConductSignal;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class StrikeRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    private static StrikeService.Strike strike(String status, Instant expires) {
        return new StrikeService.Strike(UUID.randomUUID(), UUID.randomUUID(), "policy", "motivo", null, status,
                "system", NOW.minusSeconds(60), null, null, expires, null);
    }

    @Test
    void onlyAConfirmedStrikeInsideItsTwelveMonthsCounts() {
        assertThat(strike("active", NOW.plusSeconds(1)).activeAt(NOW)).isTrue();
        assertThat(strike("active", NOW).activeAt(NOW)).isFalse();
        assertThat(strike("suggested", null).activeAt(NOW)).isFalse();
        assertThat(strike("removed", NOW.plusSeconds(3600)).activeAt(NOW)).isFalse();
        assertThat(strike("dismissed", null).activeAt(NOW)).isFalse();
    }

    @Test
    void theDefaultsAreTwelveMonthsAndThreeStrikes() {
        ConductProperties defaults = new ConductProperties(0, 0, -1);
        assertThat(defaults.strikeMonths()).isEqualTo(12);
        assertThat(defaults.banAt()).isEqualTo(3);
        assertThat(defaults.aiDailyUsd()).isZero();
    }

    @Test
    void everySignalKindMatchesAValueTheDatabaseAccepts() {
        // conduct.strikes.kind: moderation, policy, ai_abuse, refund_abuse, other
        assertThat(java.util.Arrays.stream(ConductSignal.Kind.values()).map(StrikeService::kind))
                .containsExactly("moderation", "policy", "ai_abuse", "refund_abuse", "other");
    }
}
