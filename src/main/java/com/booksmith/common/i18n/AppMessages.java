package com.booksmith.common.i18n;

import org.springframework.context.support.ResourceBundleMessageSource;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Textos que o servidor monta para as pessoas (os e-mails), em {@code i18n/emails.properties} (português) e
 * {@code i18n/emails_en.properties}. Os valores entram em {0}, {1}… (MessageFormat: apóstrofo vai dobrado).
 */
public final class AppMessages {

    private static final ResourceBundleMessageSource SOURCE = new ResourceBundleMessageSource();

    static {
        SOURCE.setBasenames("i18n/emails");
        SOURCE.setDefaultEncoding(StandardCharsets.UTF_8.name());
        SOURCE.setFallbackToSystemLocale(false);
        SOURCE.setAlwaysUseMessageFormat(true);
    }

    private AppMessages() {
    }

    /** O texto da chave no idioma ({@code pt-BR}, {@code en} ou nulo = português). */
    public static String get(String locale, String key, Object... args) {
        return SOURCE.getMessage(key, args, AppLocale.EN.equals(locale) ? Locale.ENGLISH : AppLocale.PT_BR);
    }
}
