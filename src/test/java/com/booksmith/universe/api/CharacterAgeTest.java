package com.booksmith.universe.api;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CharacterAgeTest {

    private static Map<String, Universes.Trait> sheet(String age, String apparent) {
        Map<String, Universes.Trait> map = new java.util.HashMap<>();
        if (age != null) {
            map.put(CharacterAge.AGE, new Universes.Trait(age, age));
        }
        if (apparent != null) {
            map.put(CharacterAge.APPARENT_AGE, new Universes.Trait(apparent, apparent));
        }
        return map;
    }

    @Test
    void readsMonthsYearsAndNewbornsInPortugueseAndEnglish() {
        assertThat(CharacterAge.months("6 meses")).isEqualTo(6);
        assertThat(CharacterAge.months("1 ano e 6 meses")).isEqualTo(18);
        assertThat(CharacterAge.months("32 anos")).isEqualTo(384);
        assertThat(CharacterAge.months("32")).isEqualTo(384);
        assertThat(CharacterAge.months("10 months")).isEqualTo(10);
        assertThat(CharacterAge.months("recém-nascido")).isZero();
        assertThat(CharacterAge.months("3 semanas")).isZero();
        assertThat(CharacterAge.months("parece jovem")).isNull();
        assertThat(CharacterAge.months(null)).isNull();
    }

    @Test
    void theWrittenAgeWinsOverTheApparentOne() {
        assertThat(CharacterAge.of(sheet("6 meses", "child")).band()).isEqualTo("baby");
        assertThat(CharacterAge.of(sheet("2 anos", null)).band()).isEqualTo("toddler");
        assertThat(CharacterAge.of(sheet("sem idade", "adult")).band()).isEqualTo("adult");
    }

    @Test
    void anyHintOfAMinorOrNoAgeAtAllCountsAsMinor() {
        assertThat(CharacterAge.minor(sheet("6 meses", null))).isTrue();
        assertThat(CharacterAge.minor(sheet(null, "baby"))).isTrue();
        assertThat(CharacterAge.minor(sheet(null, "toddler"))).isTrue();
        assertThat(CharacterAge.minor(sheet("17 anos", "adult"))).isTrue();
        // Aparência de criança continua menor, mesmo com "20 anos" escrito
        assertThat(CharacterAge.minor(sheet("20 anos", "child"))).isTrue();
        assertThat(CharacterAge.minor(sheet(null, null))).isTrue();
        assertThat(CharacterAge.minor(sheet("40 anos", null))).isFalse();
        assertThat(CharacterAge.minor(sheet(null, "elderly"))).isFalse();
    }
}
