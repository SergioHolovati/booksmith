package com.booksmith.marketing.internal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import static com.booksmith.common.text.HtmlText.escape;
import static com.booksmith.common.text.HtmlText.meta;

/**
 * A prévia do link da página do livro ({@code /l/<endereço>}) para quem não roda o app (WhatsApp, Instagram,
 * Telegram, buscadores): um HTML mínimo com título, slogan ou logline e a capa nas etiquetas Open Graph. O Caddy manda
 * só esses robôs para cá (pelo User-Agent); pessoas recebem o app. Tudo escapado: o texto é do autor. Não conta visita.
 */
@Service
public class MarketingShare {

    static final int DESCRIPTION_MAX = 200;

    private final MarketingService marketing;
    private final String siteUrl;

    MarketingShare(MarketingService marketing,
                   @Value("${booksmith.security.frontend-url:http://localhost:4200}") String siteUrl) {
        this.marketing = marketing;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
    }

    public String page(String slug) {
        return html(marketing.preview(slug), siteUrl);
    }

    static String html(MarketingService.PublicPage page, String siteUrl) {
        String url = siteUrl + "/l/" + page.slug();
        String description = shorten(!page.slogan().isBlank() ? page.slogan() + " " + page.logline() : page.logline());
        String image = page.coverUrl() == null || page.coverUrl().isBlank() ? null
                : page.coverUrl().startsWith("http") ? page.coverUrl() : siteUrl + page.coverUrl();
        StringBuilder html = new StringBuilder(1024)
                .append("<!doctype html><html lang=\"pt-BR\"><head><meta charset=\"utf-8\">")
                .append("<title>").append(escape(page.title())).append("</title>")
                .append(meta("name", "description", description))
                .append(meta("property", "og:type", "book"))
                .append(meta("property", "og:site_name", "Booksmith"))
                .append(meta("property", "og:title", page.title()))
                .append(meta("property", "og:description", description))
                .append(meta("property", "og:url", url))
                .append(meta("name", "twitter:card", image == null ? "summary" : "summary_large_image"));
        if (image != null) {
            html.append(meta("property", "og:image", image)).append(meta("property", "og:image:alt", "Capa de " + page.title()));
        }
        return html.append("<link rel=\"canonical\" href=\"").append(escape(url)).append("\">")
                .append("</head><body><h1>").append(escape(page.title())).append("</h1><p>").append(escape(description))
                .append("</p><p><a href=\"").append(escape(url)).append("\">Ver o livro</a></p></body></html>")
                .toString();
    }

    static String shorten(String text) {
        String flat = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return flat.length() <= DESCRIPTION_MAX ? flat : flat.substring(0, DESCRIPTION_MAX - 1).strip() + "…";
    }
}
