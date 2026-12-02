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
