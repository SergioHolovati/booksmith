package com.booksmith.common.i18n;

import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class AppMessagesTest {

    @Test
    void theEmailsHaveTheSameKeysInBothLanguages() throws Exception {
        assertThat(load("/i18n/emails_en.properties").keySet()).isEqualTo(load("/i18n/emails.properties").keySet());
    }

    @Test
    void theServerTextsHaveTheSameKeysInBothLanguages() throws Exception {
        assertThat(load("/i18n/texts_en.properties").keySet()).isEqualTo(load("/i18n/texts.properties").keySet());
    }

    @Test
    void serverTextsWithArgumentsAndPlurals() {
        assertThat(AppMessages.get(AppLocale.EN, "server.printCheck.page_count_missing", 1030, 2))
                .isEqualTo("1030 pages: printers print in multiples of 4; 2 to go.");
        assertThat(AppMessages.get(AppLocale.PT, "server.printCover.a_lombada_da_sua", "12", 240, "13"))
                .startsWith("A lombada da sua capa tem 12 mm");
        assertThat(AppMessages.get(AppLocale.EN, "server.structureAnalyzer.titulo_menor_que_o"))
                .isEqualTo("Heading smaller than the chapters'");
    }

    @Test
    void englishPortugueseAndTheDefault() {
        assertThat(AppMessages.get(AppLocale.EN, "login_locked.body", 5, 15))
                .isEqualTo("Someone got your account's password wrong 5 times in a row. For security, we've blocked new "
                        + "attempts for 15 minutes.");
        assertThat(AppMessages.get(AppLocale.PT, "recovery_used.body", 9)).endsWith("Restam 9.");
        assertThat(AppMessages.get(null, "mfa_off.title")).isEqualTo("Verificação em duas etapas desativada");
    }

    private static Properties load(String path) throws Exception {
        Properties table = new Properties();
        try (var in = AppMessagesTest.class.getResourceAsStream(path)) {
            table.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return table;
    }
}
