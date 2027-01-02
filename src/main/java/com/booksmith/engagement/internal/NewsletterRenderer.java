package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Plan;
import com.booksmith.engagement.internal.TipCatalog.Tip;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

/**
 * O HTML de uma edição da newsletter: a abertura, as dicas (as de outro plano com "no plano X"), as novidades, o
 * desafio do mês e o rodapé com o descadastro. Tabela e estilo em linha, como os leitores de e-mail aceitam. Todo
 * texto escrito pela equipe é escapado; quebras de linha viram parágrafos.
 */
final class NewsletterRenderer {

    private static final String P = "<p style=\"margin:0 0 14px;font:16px/1.55 Georgia,serif;color:#222\">";
    private static final String H2 = "<h2 style=\"margin:26px 0 10px;font:bold 19px Arial,sans-serif;color:#111\">";

    private NewsletterRenderer() {
    }

    /** O que a edição leva, num idioma. */
    record Content(String intro, String news, List<Tip> tips) {
    }

    static String render(Content content, boolean en, Plan plan, LocalDate today, String appUrl,
                         String unsubscribeUrl) {
        StringBuilder html = new StringBuilder(4096);
        html.append("<div style=\"max-width:600px\">");
        paragraphs(html, content.intro());
        if (!content.tips().isEmpty()) {
            html.append(H2).append(en ? "Did you know?" : "Você sabia?").append("</h2>");
            for (Tip tip : content.tips()) {
                html.append("<div style=\"margin:0 0 14px;padding:12px 14px;border-left:3px solid #ff7a1a;"
                        + "background:#faf6f0\">");
                html.append("<p style=\"margin:0;font:16px/1.55 Georgia,serif;color:#222\">")
                        .append(escape(en ? tip.en() : tip.pt())).append("</p>");
                if (!TipCatalog.includedIn(tip, plan)) {
                    html.append("<p style=\"margin:6px 0 0;font:13px Arial,sans-serif;color:#8a5a2b\">")
                            .append(en ? "On the " + TipCatalog.label(tip.from(), true) + " plan."
                                    : "No plano " + tip.from().label() + ".").append("</p>");
                }
                if (tip.help() != null) {
                    html.append("<p style=\"margin:6px 0 0;font:13px Arial,sans-serif\"><a href=\"")
                            .append(escape(appUrl + "/ajuda/" + tip.help()))
                            .append("\" style=\"color:#c45a00\">").append(en ? "How it works" : "Como funciona")
                            .append("</a></p>");
                }
                html.append("</div>");
            }
        }
        if (!content.news().isBlank()) {
            html.append(H2).append(en ? "What's new" : "Novidades").append("</h2>");
            paragraphs(html, content.news());
        }
        html.append(H2).append(en ? "This month's challenge" : "O desafio do mês").append("</h2>");
        String month = today.getMonth().getDisplayName(TextStyle.FULL, en ? Locale.ENGLISH : Locale.of("pt", "BR"));
        html.append(P).append(en
                ? "The " + month + " writing challenge is on: pick a goal of 5, 10, 30 or 50 thousand words on the "
                + "home screen. Only what you write counts."
                : "O desafio de escrita de " + month + " está aberto: escolha uma meta de 5, 10, 30 ou 50 mil "
                + "palavras na tela inicial. Conta só o que você escreve.").append("</p>");
        html.append("<p style=\"margin:22px 0\"><a href=\"").append(escape(appUrl + "/home"))
                .append("\" style=\"display:inline-block;padding:12px 22px;border-radius:999px;background:#ff7a1a;"
                        + "color:#111;font:bold 15px Arial,sans-serif;text-decoration:none\">")
                .append(en ? "Open Booksmith" : "Abrir o Booksmith").append("</a></p>");
        html.append("<p style=\"margin:28px 0 0;font:12px/1.5 Arial,sans-serif;color:#777\">")
                .append(en
                        ? "You get this email because you chose to receive Booksmith tips. "
                        : "Você recebe este e-mail porque escolheu receber as dicas do Booksmith. ")
                .append("<a href=\"").append(escape(unsubscribeUrl)).append("\" style=\"color:#777\">")
                .append(en ? "Unsubscribe" : "Não quero mais receber").append("</a>. ")
                .append("BGS SYSTEMS LTDA · CNPJ 69.355.291/0001-37</p>");
        html.append("</div>");
        return html.toString();
    }

    private static void paragraphs(StringBuilder html, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String part : text.strip().split("\\R\\s*\\R")) {
            html.append(P).append(escape(part.strip()).replaceAll("\\R", "<br>")).append("</p>");
        }
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
