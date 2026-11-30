package com.booksmith.assist.internal.illustration;

import com.booksmith.universe.api.Universes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SheetPromptTest {

    private static Universes.KnownEntity character(String apparentAge) {
        Map<String, Universes.Trait> appearance = apparentAge == null ? Map.of()
                : Map.of("apparentAge", new Universes.Trait(apparentAge, apparentAge));
        return new Universes.KnownEntity(UUID.randomUUID(), "character", "Ben", List.of(), appearance);
    }

    @Test
    void theSheetDescribesClothesInThePositiveWithoutWordsTheGeneratorFilterFlags() {
        var style = new IllustrationPrompt.Style("watercolor", true, "warm", "medium", "plain");
        String prompt = IllustrationPrompt.sheet(style, new IllustrationPrompt.Person("Ben", Map.of("apparentAge", "Criança")));
        assertThat(prompt).contains("everyday clothes").contains("turnaround");
        assertThat(prompt.toLowerCase()).doesNotContain("nud", "sexual", "minor", "suggestive");
    }

    @Test
    void adjustingAFrameChangesOnlyWhatTheAuthorAskedAndKeepsTheRest() {
        var style = new IllustrationPrompt.Style("anime", true, "vibrant", "rich", "scene");
        String prompt = IllustrationPrompt.frameEdit(style, "Lia no alto do farol", "o lampião na mão esquerda",
                List.of(new IllustrationPrompt.Person("Lia", Map.of())), "faces and bodies exactly as in the character portraits");
        assertThat(prompt).startsWith("Edit the first reference image")
                .contains("Change only this: o lampião na mão esquerda", "Keep everything else exactly the same",
                        "character portraits", "Lia no alto do farol");
    }

    @Test
    void childrenTeensAndCharactersWithoutAnAgeGetTheStrictestFilter() {
        assertThat(IllustrationService.isMinor(character("child"))).isTrue();
        assertThat(IllustrationService.isMinor(character("teen"))).isTrue();
        assertThat(IllustrationService.isMinor(character(null))).isTrue();
        assertThat(IllustrationService.isMinor(character("adult"))).isFalse();
        assertThat(IllustrationService.isMinor(character("elderly"))).isFalse();
    }
}
