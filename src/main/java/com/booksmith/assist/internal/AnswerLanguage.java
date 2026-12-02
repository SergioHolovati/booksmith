package com.booksmith.assist.internal;

import com.booksmith.common.i18n.AppLocale;

/**
 * O idioma da resposta da IA: as instruções são escritas em português e pedem a resposta "em português do Brasil";
 * para quem usa o app em inglês, a resposta sai em inglês.
 */
final class AnswerLanguage {

    private AnswerLanguage() {
    }

    /** As instruções para o pedido em andamento (o idioma do cabeçalho {@code Accept-Language}). */
    static String adapt(String system) {
        return adapt(system, AppLocale.current());
    }

    static String adapt(String system, String locale) {
        if (!AppLocale.EN.equals(locale)) {
            return system;
        }
        return system.replace("português do Brasil", "inglês (English)").replace("em português", "em inglês (English)")
                + "\n\nIMPORTANTE: todo texto para a pessoa (ideias, perguntas, explicações, motivos e respostas) sai em "
                + "inglês (English). Trechos citados do livro ficam como estão no livro.";
    }
}
