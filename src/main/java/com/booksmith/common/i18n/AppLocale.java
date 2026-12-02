package com.booksmith.common.i18n;

import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

/**
 * Os idiomas do Booksmith: português do Brasil (o padrão) e inglês. Qualquer outro idioma pedido vira inglês, que é o
 * idioma de quem não é do Brasil.
 */
public final class AppLocale {

    public static final String PT = "pt-BR";
    public static final String EN = "en";
    public static final Locale PT_BR = Locale.of("pt", "BR");

    private AppLocale() {
    }

    /** {@code pt-BR} para português (de qualquer país), {@code en} para o resto. */
    public static String of(Locale locale) {
        return locale != null && "pt".equals(locale.getLanguage()) ? PT : EN;
    }

    /** O idioma do pedido em andamento (cabeçalho {@code Accept-Language}; sem cabeçalho, português). */
    public static String current() {
        return of(LocaleContextHolder.getLocale());
    }

    /** Aceita só os dois valores; o resto é {@code null}. */
    public static String valid(String value) {
        return PT.equals(value) || EN.equals(value) ? value : null;
    }
}
