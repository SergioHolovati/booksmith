package com.booksmith.common.error;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ProblemTranslationTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(mock(ApplicationEventPublisher.class),
            messages());

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("i18n/problems");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        source.setAlwaysUseMessageFormat(false);
        return source;
    }

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void inEnglishTheMessageComesFromTheTableByCodeWithTheValues() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var locked = new ApiException(HttpStatus.TOO_MANY_REQUESTS, "login_locked", "Bloqueado por 15 minutos.")
                .withArgs(15);
        assertThat(handler.handleApiException(locked).getDetail())
                .isEqualTo("Too many failed attempts. For security, sign-in to this account is locked for 15 minutes.");
        assertThat(handler.handleApiException(locked).getProperties()).containsEntry("code", "login_locked");

        var wrong = ApiException.unauthorized("E-mail ou senha inválidos.").withMessageKey("invalid_credentials");
        assertThat(handler.handleApiException(wrong).getDetail()).isEqualTo("Incorrect email or password.");
        assertThat(handler.handleApiException(wrong).getProperties()).containsEntry("code", "unauthorized");
    }

    @Test
    void inPortugueseOrWithoutATranslationThePortugueseTextStays() {
        LocaleContextHolder.setLocale(Locale.of("pt", "BR"));
        assertThat(handler.handleApiException(ApiException.notFound("invite_not_found", "Convite não encontrado."))
                .getDetail()).isEqualTo("Convite não encontrado.");

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(handler.handleApiException(ApiException.notFound("something_new", "Algo novo.")).getDetail())
                .isEqualTo("Algo novo.");
    }

    @Test
    void everyTranslationIsFilledIn() throws Exception {
        Properties table = new Properties();
        try (var in = getClass().getResourceAsStream("/i18n/problems_en.properties")) {
            table.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        assertThat(table).isNotEmpty();
        table.forEach((key, value) -> assertThat(value.toString()).as(key.toString()).isNotBlank());
    }
}
