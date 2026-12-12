package com.booksmith.shelf.internal;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ShelfGlossaryTest {

    @Test
    void findsTheSentenceOfTheFirstAppearanceByNameOrAlias() {
        String text = "Choveu a noite toda. O velho do farol acendeu a luz. Depois, Tomás chegou ao porto.";

        assertThat(ShelfGlossary.firstSeen(text, List.of("Tomás Vel", "Tomás")))
                .contains("Depois, Tomás chegou ao porto.");
        assertThat(ShelfGlossary.firstSeen(text, List.of("Lia"))).isEmpty();
    }

    @Test
    void wholeWordsOnlyAndShortNamesAreIgnored() {
        String text = "O Vale Escuro ficou para trás. Al tinha medo.";

        assertThat(ShelfGlossary.firstSeen(text, List.of("Vale"))).contains("O Vale Escuro ficou para trás.");
        assertThat(ShelfGlossary.firstSeen(text, List.of("Val"))).isEmpty();
        assertThat(ShelfGlossary.firstSeen(text, List.of("Al"))).isEmpty();
    }

    @Test
    void longSentencesAreClippedAndHtmlBecomesText() {
        String longSentence = "Lia " + "andou ".repeat(80) + "até o fim.";

        assertThat(ShelfGlossary.firstSeen(longSentence, List.of("Lia")).orElseThrow())
                .hasSize(ShelfGlossary.MAX_EXCERPT).endsWith("…");
        assertThat(ShelfGlossary.plain("<p>Lia &amp; Tomás</p><p>no&nbsp;café</p>")).isEqualTo("Lia & Tomás no café");
    }
}
