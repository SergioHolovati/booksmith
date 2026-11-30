package com.booksmith.novela.internal;

import com.booksmith.universe.api.Universes;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NovelaServiceTest {

    private static Universes.KnownEntity character(Map<String, String> values) {
        Map<String, Universes.Trait> appearance = new HashMap<>();
        values.forEach((k, v) -> appearance.put(k, new Universes.Trait(v, v)));
        return new Universes.KnownEntity(UUID.randomUUID(), "character", "Lia", List.of(), appearance);
    }

    @Test
    void anEmptySheetListsWhatTheVideoNeeds() {
        assertThat(NovelaService.missing(character(Map.of())))
                .contains("Espécie", "Idade aparente", "Cor do cabelo", "Porte físico", "Roupa (estilo ou roupa típica)")
                .doesNotContain("Barba e bigode");
    }

    @Test
    void beardCountsOnlyForMasculineCharacters() {
        Map<String, String> full = new HashMap<>(Map.of("species", "human", "apparentAge", "adult", "gender", "masculine",
                "skinTone", "medium", "eyeColor", "brown", "hairColor", "black", "hairLength", "short",
                "build", "athletic", "clothingStyle", "casual", "height", "1.80m"));
        assertThat(NovelaService.missing(character(full))).containsExactly("Barba e bigode");
        full.put("facialHair", "stubble");
        assertThat(NovelaService.missing(character(full))).isEmpty();
    }
}
