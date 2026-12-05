package com.booksmith.assist.internal.illustration;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorldPromptTest {

    private static final IllustrationPrompt.Style STYLE =
            new IllustrationPrompt.Style("anime", true, "vibrant", "rich", "scene");

    @Test
    void aPlaceSheetShowsTheSamePlaceFromSeveralSidesWithoutPeople() {
        String prompt = IllustrationPrompt.world(STYLE, "location", "Farol da ilha", "farol branco de pedra", false);
        assertThat(prompt).contains("Environment reference sheet", "Farol da ilha: farol branco de pedra",
                "three panels", "no people").doesNotContain("LAST reference");
    }

    @Test
    void aPropSheetIsATurnaroundOnWhiteWithTheAuthorsExampleLast() {
        String prompt = IllustrationPrompt.world(STYLE, "prop", "Colar", "colar de prata com uma pedra azul", true);
        assertThat(prompt).contains("Prop reference sheet", "front view", "no people, no hands", "LAST reference image");
    }

    @Test
    void theFrameSaysWhichReferenceIsThePlaceAndWhichIsTheObject() {
        assertThat(IllustrationPrompt.worldRefs(List.of("location", "prop"), List.of("Farol", "Colar"), 3))
                .contains("reference image 3 is the place Farol", "reference image 4 is the object Colar");
    }
}
