package com.booksmith.export.internal;

import com.booksmith.common.i18n.AppMessages;

import java.util.function.Supplier;

/**
 * Os textos fixos que saem dentro do livro ("Sumário", "Capítulo 3", "Créditos", o aviso de edição de fã), no idioma
 * do livro. O idioma vale durante a geração de um arquivo ({@link #in}); os escritores (ePub, PDF, Word) só pedem o
 * texto pela chave.
 */
final class BookWords {

    private static final ThreadLocal<String> LANGUAGE = new ThreadLocal<>();

    private BookWords() {
    }

    /** Gera com os textos no idioma do livro. */
    static <T> T in(String language, Supplier<T> work) {
        String previous = LANGUAGE.get();
        LANGUAGE.set(language);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                LANGUAGE.remove();
            } else {
                LANGUAGE.set(previous);
            }
        }
    }

    /** O texto da chave ({@code i18n/book*.properties}) no idioma do livro em geração (português fora dela). */
    static String t(String key, Object... args) {
        return AppMessages.book(LANGUAGE.get(), key, args);
    }
}
