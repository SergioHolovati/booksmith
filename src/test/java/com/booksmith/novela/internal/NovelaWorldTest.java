package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NovelaWorldTest {

    private static final UUID FAROL = UUID.randomUUID();
    private static final UUID CASA = UUID.randomUUID();
    private static final UUID COLAR = UUID.randomUUID();
    private static final UUID LAMPIAO = UUID.randomUUID();
    private static final UUID DIARIO = UUID.randomUUID();
    private static final Map<UUID, String> KINDS = Map.of(FAROL, "location", CASA, "location", COLAR, "prop",
            LAMPIAO, "prop", DIARIO, "prop");

    @Test
    void aSceneKeepsOnePlaceAndTwoPropsInTheGivenOrder() {
        assertThat(NovelaWorld.fit(List.of(COLAR, FAROL, CASA, LAMPIAO, DIARIO), KINDS))
                .containsExactly(COLAR, FAROL, LAMPIAO);
        assertThat(NovelaWorld.fit(List.of(UUID.randomUUID(), FAROL), KINDS)).containsExactly(FAROL);
    }

    @Test
    void theNameAndDescriptionHaveLimits() {
        assertThat(NovelaWorld.requireName("  Farol da ilha ")).isEqualTo("Farol da ilha");
        assertThatThrownBy(() -> NovelaWorld.requireName(" ")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo("novela_world_name_invalid"));
        assertThatThrownBy(() -> NovelaWorld.requireDescription("x".repeat(401)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("novela_world_description_invalid"));
        assertThatThrownBy(() -> NovelaWorld.requireKind("character")).isInstanceOf(ApiException.class);
    }

    @Test
    void theVideoNamesThePlaceAndThePropsAfterTheCast() {
        var scene = new NovelaModel.Scene(UUID.randomUUID(), 1, "Lia acende o lampião no farol.", null, List.of(),
                null, null, true, null, null, null, "sheets", null, null);
        String prompt = ScenePrompts.referencePrompt(scene, null, "anime", List.of(new ScenePrompts.Cast("Lia", "a")),
                Map.of(), List.of(new ScenePrompts.Place("location", "Farol da ilha", "b"),
                        new ScenePrompts.Place("prop", "Lampião", "c")));
        assertThat(prompt).contains("Lia looks exactly like @Image2",
                "The place, Farol da ilha, looks exactly like @Image3", "The Lampião looks exactly like @Image4");
        String edit = ScenePrompts.editPrompt("ela sorri", List.of(new ScenePrompts.Cast("Lia", "a")),
                List.of(new ScenePrompts.Place("prop", "Lampião", "c")));
        assertThat(edit).contains("Lia looks exactly like @Image1", "The Lampião looks exactly like @Image2");
    }
}
