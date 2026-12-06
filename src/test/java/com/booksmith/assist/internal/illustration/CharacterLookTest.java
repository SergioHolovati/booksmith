package com.booksmith.assist.internal.illustration;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CharacterLookTest {

    private static final IllustrationPrompt.Style FILM =
            new IllustrationPrompt.Style(IllustrationPrompt.novelaArt("realistic"), true, "vibrant", "rich", "white");

    private static IllustrationPrompt.Person ben() {
        Map<String, String> traits = new LinkedHashMap<>();
        traits.put("age", "6 meses");
        traits.put("apparentAge", "child");      // a idade escrita vale mais
        traits.put("gender", "masculine");
        traits.put("skinTone", "fair");
        traits.put("eyeColor", "blue");
        traits.put("hairColor", "blond");
        traits.put("hairLength", "short");
        traits.put("build", "athletic");          // bebê não tem porte de adulto
        traits.put("shoulders", "broad");         // fora do prompt
        traits.put("facialHair", "full_beard");   // só adulto
        return new IllustrationPrompt.Person("Ben", traits);
    }

    private static IllustrationPrompt.Person dragon() {
        Map<String, String> traits = new LinkedHashMap<>();
        traits.put("species", "dragon");
        traits.put("apparentAge", "adult");
        traits.put("skinTone", "green");
        traits.put("eyeColor", "golden");
        traits.put("fantasy", "wings,tail,horns");
        traits.put("hairColor", "black");         // criatura não tem cabelo
        traits.put("clothingStyle", "medieval");  // nem roupa
        traits.put("height", "9,5");
        return new IllustrationPrompt.Person("Ignis", traits);
    }

    @Test
    void aSixMonthOldIsABabyNotASixYearOld() {
        String described = IllustrationPrompt.describe(ben());

        assertThat(described).startsWith("Ben, a 6-month-old baby boy, a real infant with baby proportions");
        assertThat(described).contains("fair skin", "blue eyes", "soft wispy blond baby hair",
                "wearing a soft cotton baby onesie");
        assertThat(described).doesNotContain("athletic", "beard", "shoulders", "child", "year-old");
    }

    @Test
    void theBabySheetSitsAndTheFaceOptionsChangeBabyFeatures() {
        String sheet = IllustrationPrompt.sheet(FILM, ben(), true);
        String face = IllustrationPrompt.face(FILM, ben(), 1);

        assertThat(sheet).contains("whole baby sitting on the floor", "calm, smiling, curious")
                .doesNotContain("standing");
        assertThat(face).startsWith("Close-up portrait of Ben, a 6-month-old baby boy").contains("big curious eyes")
                .doesNotContain("jawline");
        assertThat((sheet + face).toLowerCase()).doesNotContain("nud", "sexual", "minor", "suggestive");
    }

    @Test
    void aDragonIsARealDragonWithoutHairOrHumanClothes() {
        String described = IllustrationPrompt.describe(dragon());

        assertThat(described).startsWith("Ignis, a dragon, a true dragon, not humanoid: reptilian body on four legs")
                .contains("large membranous wings", "green scales", "golden eyes", "wings, a tail, horns",
                        "about 9.5 m tall");
        assertThat(described).doesNotContain("hair", "wearing", "medieval", " man", "person");

        String sheet = IllustrationPrompt.sheet(FILM, dragon());
        assertThat(sheet).startsWith("Creature reference sheet").contains("natural stance")
                .doesNotContain("standing neutral pose", "arms relaxed", "dressed");
        assertThat(IllustrationPrompt.face(FILM, dragon(), 0)).startsWith("Close-up portrait of the head of Ignis");
    }

    @Test
    void aSpeciesWrittenInPortugueseStillBecomesTheAnimal() {
        var rex = new IllustrationPrompt.Person("Rex", Map.of("species", "Cachorro vira-lata", "apparentAge", "baby"));

        assertThat(IllustrationPrompt.describe(rex)).startsWith("Rex, a baby dog, a real dog with natural animal "
                + "anatomy on four legs, not anthropomorphic");
        assertThat(CharacterLook.kind(Map.of("species", "elf"))).isEqualTo(CharacterLook.Kind.HUMAN);
        assertThat(CharacterLook.kind(Map.of("species", "werewolf"))).isEqualTo(CharacterLook.Kind.HUMAN);
    }

    @Test
    void theFilmStyleAsksForAPhotoNotARealisticDrawing() {
        String face = IllustrationPrompt.face(FILM, new IllustrationPrompt.Person("Lia",
                Map.of("apparentAge", "adult", "gender", "feminine")), 0);

        assertThat(face).startsWith("Casting headshot: head-and-shoulders portrait of Lia, an adult woman")
                .contains("photorealistic live-action film still", "35mm", "not a drawing",
                        "natural cinematic color grading", "plain white studio backdrop")
                .doesNotContain("realistic illustration", "vibrant saturated palette");
        assertThat(IllustrationPrompt.novelaArt("anime")).isEqualTo("anime");
        assertThat(IllustrationPrompt.scene(FILM, "Lia abre a porta", null, java.util.List.of(), null, null, null,
                null)).startsWith("Film still: Lia abre a porta");
    }

    @Test
    void grownUpsKeepBeardAndBuildAndMinorsNeverGetABodyShape() {
        var tomas = new IllustrationPrompt.Person("Tomás", Map.of("apparentAge", "middle_aged", "gender", "masculine",
                "facialHair", "full_beard", "build", "stocky", "species", "dwarf"));
        assertThat(IllustrationPrompt.describe(tomas)).startsWith("Tomás, a middle-aged dwarf man (")
                .contains("a full beard", "stocky build");

        var teen = new IllustrationPrompt.Person("Ana", Map.of("apparentAge", "teen", "gender", "feminine",
                "build", "curvy"));
        assertThat(IllustrationPrompt.describe(teen)).startsWith("Ana, a teenage girl").doesNotContain("curvy");
    }

    @Test
    void anEightYearOldGetsTheRightArticle() {
        assertThat(CharacterLook.subject(Map.of("age", "8 anos", "gender", "feminine"))).isEqualTo("an 8-year-old girl");
        assertThat(CharacterLook.subject(Map.of("age", "recém-nascida"))).startsWith("a newborn baby");
    }
}
