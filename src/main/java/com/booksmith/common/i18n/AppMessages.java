package com.booksmith.common.i18n;

import org.springframework.context.support.ResourceBundleMessageSource;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Textos que o servidor monta para as pessoas: os e-mails e avisos ({@code i18n/emails*}, {@code i18n/texts*}, no
 * idioma da conta) e o que sai dentro do livro exportado ({@code i18n/book*}, no idioma do livro). Os valores entram em {0}, {1}… (MessageFormat: apóstrofo vai dobrado).
 */
public final class AppMessages {

    private static final ResourceBundleMessageSource SOURCE = source("i18n/emails", "i18n/texts");
    private static final ResourceBundleMessageSource BOOK = source("i18n/book");

    private static ResourceBundleMessageSource source(String... basenames) {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames(basenames);
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        source.setAlwaysUseMessageFormat(true);
        return source;
    }

    private AppMessages() {
    }

    /** O texto da chave no idioma ({@code pt-BR}, {@code en} ou nulo = português). */
    public static String get(String locale, String key, Object... args) {
        return SOURCE.getMessage(key, args, AppLocale.EN.equals(locale) ? Locale.ENGLISH : AppLocale.PT_BR);
    }

    /** O texto do pedido em andamento (idioma do cabeçalho {@code Accept-Language}). */
    public static String current(String key, Object... args) {
        return get(AppLocale.current(), key, args);
    }

    /**
     * Texto que sai dentro do livro, no idioma dele ({@code pt-BR}, {@code pt-PT}, {@code en}, {@code es}); português
     * para os outros.
     */
    public static String book(String language, String key, Object... args) {
        String lang = language == null ? "" : language.toLowerCase(Locale.ROOT);
        Locale locale = lang.startsWith("en") ? Locale.ENGLISH : lang.startsWith("es") ? Locale.of("es") : AppLocale.PT_BR;
        return BOOK.getMessage(key, args, locale);
    }
}
