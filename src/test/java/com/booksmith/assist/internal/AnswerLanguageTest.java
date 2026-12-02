package com.booksmith.assist.internal;

import com.booksmith.common.i18n.AppLocale;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerLanguageTest {

    @Test
    void inEnglishTheAnswerIsAskedInEnglish() {
        String system = "- Escreva em português do Brasil, de forma simples e direta.";
        assertThat(AnswerLanguage.adapt(system, AppLocale.PT)).isEqualTo(system);
        assertThat(AnswerLanguage.adapt(system, AppLocale.EN))
                .startsWith("- Escreva em inglês (English), de forma simples e direta.")
                .contains("todo texto para a pessoa");
    }
}
