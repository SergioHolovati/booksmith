package com.booksmith.export.internal;

import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class BookWordsTest {

    @Test
    void theBookTextsFollowTheBooksLanguageOnlyWhileTheFileIsMade() {
        assertThat(BookWords.in("en", () -> BookWords.t("contents"))).isEqualTo("Contents");
        assertThat(BookWords.in("es", () -> BookWords.t("chapter_n", 3))).isEqualTo("Capítulo 3");
        assertThat(BookWords.in("pt-PT", () -> BookWords.t("contents"))).isEqualTo("Sumário");
        assertThat(BookWords.in("en", () -> BookWords.t("copyright", 2026, "Lia"))).isEqualTo("Copyright © 2026 by Lia.");
        assertThat(BookWords.t("contents")).isEqualTo("Sumário");
    }

    @Test
    void theThreeLanguagesHaveTheSameKeys() throws Exception {
        var pt = load("/i18n/book.properties").keySet();
        assertThat(load("/i18n/book_en.properties").keySet()).isEqualTo(pt);
        assertThat(load("/i18n/book_es.properties").keySet()).isEqualTo(pt);
    }

    private static Properties load(String path) throws Exception {
        Properties table = new Properties();
        try (var in = BookWordsTest.class.getResourceAsStream(path)) {
            table.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return table;
    }
}
