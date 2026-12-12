package com.booksmith.novela.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.NovelaLimits;
import com.booksmith.billing.api.Plan;
import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;

class NovelaTiersTest {

    private static final UUID FREE = UUID.randomUUID();
    private static final UUID WRITER = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();

    private static NovelaTiers tiers() {
        Map<UUID, Plan> plans = Map.of(FREE, Plan.GRATIS, WRITER, Plan.ESCRITOR, OWNER, Plan.GRATIS);
        Entitlements entitlements = new Entitlements() {
            @Override
            public Plan plan(UUID userId) {
                return plans.get(userId);
            }

            @Override
            public void requireRoom(UUID userId, long current, int limit, int technicalCap, String what) {
            }

            @Override
            public void requireFeature(UUID userId, boolean allowed, String feature) {
            }
        };
        NovelaTiers tiers = new NovelaTiers(new NovelaProperties(Set.of(), Set.of(), Set.of(OWNER)));
        tiers.setEntitlements(entitlements);
        return tiers;
    }

    @Test
    void theFreePlanIsHaikuTextOnlyOneVersion720pAndFiveSeconds() {
        assertThat(NovelaLimits.of(Plan.GRATIS)).isEqualTo(new NovelaLimits(false, false, 1, "720p", 5));
        assertThat(NovelaLimits.of(Plan.ESCRITOR)).isEqualTo(new NovelaLimits(true, true, 2, "1080p", 15));
        assertThat(NovelaLimits.of(Plan.AUTOR)).isEqualTo(NovelaLimits.of(Plan.ESCRITOR));
    }

    @Test
    void eachAccountGetsItsPlanAndTheUnlimitedOwnerGetsThePaidOne() {
        NovelaTiers tiers = tiers();
        assertThat(tiers.of(FREE)).isEqualTo(NovelaLimits.BASIC);
        assertThat(tiers.of(WRITER)).isEqualTo(NovelaLimits.PRECISE);
        assertThat(tiers.of(OWNER)).isEqualTo(NovelaLimits.PRECISE);
    }

    @Test
    void theFreePlanCannotUseImagesNorScenesLongerThanFiveSeconds() {
        NovelaTiers tiers = tiers();
        assertThatThrownBy(() -> tiers.requireImages(FREE)).isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("code", "novela_images_plan");
        assertThatThrownBy(() -> tiers.requireSeconds(FREE, 10)).isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("code", "novela_seconds_plan");
        assertThatNoException().isThrownBy(() -> tiers.requireSeconds(FREE, 5));
        assertThatNoException().isThrownBy(() -> tiers.requireSeconds(FREE, null));
        assertThatNoException().isThrownBy(() -> tiers.requireImages(WRITER));
        assertThatNoException().isThrownBy(() -> tiers.requireSeconds(WRITER, 15));
    }
}
