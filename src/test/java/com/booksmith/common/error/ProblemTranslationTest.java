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

    /**
     * Todo erro que a API devolve tem tradução: o código (ou a chave de withMessageKey) de cada ApiException do
     * código-fonte está na tabela. Os da equipe (staff_*) ficam em português: o backoffice é só em português.
     */
    @Test
    void everyErrorInTheSourceHasAnEnglishTranslation() throws Exception {
        Properties table = new Properties();
        try (var in = getClass().getResourceAsStream("/i18n/problems_en.properties")) {
            table.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        var call = java.util.regex.Pattern.compile("(?:ApiException\\.(?:notFound|conflict|unprocessable|badRequest)"
                + "|new ApiException)\\(\\s*(?:HttpStatus\\.\\w+\\s*,\\s*)?\"([a-z_]+)\"");
        var key = java.util.regex.Pattern.compile("withMessageKey\\(\"([a-z_.0-9]+)\"\\)");
        java.util.Set<String> missing = new java.util.TreeSet<>();
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = java.nio.file.Files.readString(file);
                var keys = key.matcher(source);
                while (keys.find()) {
                    if (!keys.group(1).startsWith("staff_") && !table.containsKey(keys.group(1))) {
                        missing.add(keys.group(1));
                    }
                }
                var calls = call.matcher(source);
                while (calls.find()) {
                    String code = calls.group(1);
                    if (code.endsWith("_")) {
                        continue; // código montado na hora ("shelf_invalid_" + campo): tem chave própria
                    }
                    // o código, ou as chaves próprias dele (codigo.1, codigo.2…)
                    boolean translated = table.containsKey(code)
                            || table.keySet().stream().anyMatch(k -> k.toString().startsWith(code + "."));
                    if (!code.startsWith("staff_") && !translated) {
                        missing.add(code);
                    }
                }
            }
        }
        assertThat(missing).as("erros sem tradução em i18n/problems_en.properties").isEmpty();
    }

    /** Toda mensagem de validação escrita numa anotação ({@code message = "..."}) tem tradução, pela própria mensagem. */
    @Test
    void everyValidationMessageHasAnEnglishTranslation() throws Exception {
        Properties table = new Properties();
        try (var in = getClass().getResourceAsStream("/i18n/validation_en.properties")) {
            table.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        var annotation = java.util.regex.Pattern.compile("@\\w+\\([^)]*message = \"((?:[^\"\\\\]|\\\\.)*)\"");
        java.util.Set<String> missing = new java.util.TreeSet<>();
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                var found = annotation.matcher(java.nio.file.Files.readString(file));
                while (found.find()) {
                    String message = found.group(1).replace("\\\"", "\"");
                    if (!table.containsKey(message)) {
                        missing.add(message);
                    }
                }
            }
        }
        assertThat(missing).as("validações sem tradução em i18n/validation_en.properties").isEmpty();
    }
}
