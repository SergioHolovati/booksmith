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
        String prompt = IllustrationPrompt.sheet(style, new IllustrationPrompt.Person("Ben", Map.of("apparentAge", "child")));
        assertThat(prompt).contains("wearing simple everyday clothes", "dressed as described", "turnaround");
        assertThat(prompt.toLowerCase()).doesNotContain("nud", "sexual", "minor", "suggestive");
    }

    @Test
    void theAuthorsExampleImageGoesLastAndGuidesTheLookWithoutCopyingItsBackground() {
        var style = new IllustrationPrompt.Style("anime", true, "vibrant", "rich", "white");
        var ben = new IllustrationPrompt.Person("Ben", Map.of("apparentAge", "adult"));
        String plain = IllustrationPrompt.sheet(style, ben);
        String withExample = IllustrationPrompt.sheet(style, ben, true);
        assertThat(plain).doesNotContain("LAST reference image");
        assertThat(withExample).contains("LAST reference image is the face the author chose", "keep exactly that face",
                "in every view", "ignore its background");
        // O texto continua terminando sem letras na imagem
        assertThat(withExample).contains("no text, no labels, no watermark");
    }

    @Test
    void eachFaceOptionIsADifferentPersonOfTheAgeInTheSheetWithoutFlaggedWords() {
        var style = new IllustrationPrompt.Style("realistic", true, "vibrant", "rich", "white");
        var ben = new IllustrationPrompt.Person("Ben", Map.of("apparentAge", "child", "hairColor", "brown"));
        String first = IllustrationPrompt.face(style, ben, 0);
        String second = IllustrationPrompt.face(style, ben, 1);
        assertThat(first).startsWith("Casting headshot: head-and-shoulders portrait of Ben, a young child (")
                .contains("brown hair", "an oval face", "not a fashion model", "no text, no watermark");
        assertThat(second).contains("a square jawline").doesNotContain("an oval face");
        assertThat(first.toLowerCase()).doesNotContain("nud", "sexual", "minor", "suggestive");
    }

    @Test
    void onlyFaceZeroToThreeIsAFaceOption() {
        assertThat(IllustrationService.faceVariant("face-0")).isZero();
        assertThat(IllustrationService.faceVariant("face-3")).isEqualTo(3);
        assertThat(IllustrationService.faceVariant("face-4")).isNull();
        assertThat(IllustrationService.faceVariant("face-x")).isNull();
        assertThat(IllustrationService.faceVariant("page")).isNull();
        assertThat(IllustrationService.faceVariant(null)).isNull();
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
        assertThat(IllustrationService.isMinor(character("baby"))).isTrue();
        assertThat(IllustrationService.isMinor(character("toddler"))).isTrue();
        assertThat(IllustrationService.isMinor(character("child"))).isTrue();
        assertThat(IllustrationService.isMinor(character("teen"))).isTrue();
        assertThat(IllustrationService.isMinor(character(null))).isTrue();
        assertThat(IllustrationService.isMinor(character("adult"))).isFalse();
        assertThat(IllustrationService.isMinor(character("elderly"))).isFalse();
    }

    @Test
    void theFrameSaysHowManyPeopleAndWhichReferenceIsWhom() {
        String two = IllustrationPrompt.whoIsWho(java.util.List.of("Lia", "Ben"), java.util.List.of("Lia", "Ben"), 1);
        org.assertj.core.api.Assertions.assertThat(two).contains("Exactly 2 people in the frame: Lia, Ben",
                "no other people", "reference image 1 is Lia", "reference image 2 is Ben", "never swapped");
        // Ajuste: a referência 1 é o quadro anterior
        org.assertj.core.api.Assertions.assertThat(
                IllustrationPrompt.whoIsWho(java.util.List.of("Lia"), java.util.List.of("Lia"), 2))
                .contains("Exactly one person in the frame: Lia", "reference image 2 is Lia");
        // Sem saber de quem é cada folha, só conta
        org.assertj.core.api.Assertions.assertThat(
                IllustrationPrompt.whoIsWho(java.util.List.of("Lia", "Ben"), null, 1)).doesNotContain("reference image");
        org.assertj.core.api.Assertions.assertThat(IllustrationPrompt.whoIsWho(java.util.List.of(), null, 1))
                .isEqualTo("No people in the frame");
    }
}
