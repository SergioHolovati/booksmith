package com.booksmith.export.internal;

import com.booksmith.manuscript.api.Manuscripts.BookPages;

import java.util.ArrayList;
import java.util.List;

import static com.booksmith.export.internal.BookHtml.escape;

/**
 * As páginas antes e depois da história em XHTML, na ordem de um livro impresso: créditos (verso da folha de
 * rosto), dedicatória e epígrafe antes do sumário; agradecimentos e "sobre o autor" depois do último capítulo.
 * O mesmo HTML no ePub e no PDF.
 */
final class BookPagesHtml {

    private BookPagesHtml() {
    }

    /**
     * Uma página extra do livro.
     *
     * @param id      nome do arquivo no ePub (sem extensão) e âncora no PDF
     * @param title   o que aparece no sumário e no título da página XHTML
     * @param inToc   entra no sumário (agradecimentos e "sobre"; dedicatória e epígrafe não, como nos livros)
     */
    record Page(String id, String title, String html, boolean inToc) {
    }

    /** Créditos, dedicatória e epígrafe, as que existirem, sem ISBN. */
    static List<Page> front(BookPages pages) {
        return front(pages, null);
    }

    /**
     * Créditos, dedicatória e epígrafe. O ISBN do formato (o do impresso no PDF, o do e-book no ePub) fecha a página
     * de créditos, como nos livros; só com ISBN, a página sai só com ele.
     */
    static List<Page> front(BookPages pages, String isbn) {
        return front(pages, isbn, null);
    }

    /**
     * Idem, com a falsa folha de rosto (só o título, antes de tudo) quando o autor pede, e a ficha catalográfica
     * em quadro no fim dos créditos.
     */
    static List<Page> front(BookPages pages, String isbn, String title) {
        List<Page> front = new ArrayList<>();
        if (pages.hasHalfTitle() && title != null) {
            front.add(new Page("half-title", title, """
                    <section epub:type="halftitlepage" class="half-title">
                    <p>%s</p>
                    </section>
                    """.formatted(escape(title)), false));
        }
        if (pages.credits() != null || isbn != null || pages.catalogCard() != null) {
            String credits = pages.credits() == null ? "" : paragraphs(pages.credits());
            String line = isbn == null ? "" : "<p class=\"isbn\">ISBN " + escape(isbn) + "</p>\n";
            String card = pages.catalogCard() == null ? ""
                    : "<div class=\"catalog-card\">\n" + paragraphs(pages.catalogCard()) + "</div>\n";
            front.add(new Page("credits", BookWords.t("credits"), """
                    <section epub:type="copyright-page" class="credits">
                    %s%s%s</section>
                    """.formatted(credits, line, card), false));
        }
        if (pages.dedication() != null) {
            front.add(new Page("dedication", BookWords.t("dedication"), """
                    <section epub:type="dedication" class="dedication">
                    %s</section>
                    """.formatted(paragraphs(pages.dedication())), false));
        }
        if (pages.epigraph() != null) {
            String source = pages.epigraphSource() == null
                    ? "" : "<p class=\"epigraph-source\">— " + escape(pages.epigraphSource()) + "</p>\n";
            front.add(new Page("epigraph", BookWords.t("epigraph"), """
                    <section epub:type="epigraph" class="epigraph">
                    <div class="epigraph-text">
                    %s</div>
                    %s</section>
                    """.formatted(paragraphs(pages.epigraph()), source), false));
        }
        return front;
    }

    /** Agradecimentos e a página sobre quem escreveu (com o título escolhido, ou o nome de quem escreveu). */
    static List<Page> back(BookPages pages, String author) {
        return back(pages, author, null);
    }

    /**
     * Idem, com a foto de quem escreveu na página "sobre" ({@code photoSrc}: o endereço da imagem no arquivo, ou
     * null sem foto) e o colofão no fim.
     */
    static List<Page> back(BookPages pages, String author, String photoSrc) {
        List<Page> back = new ArrayList<>();
        if (pages.acknowledgments() != null) {
            back.add(new Page("acknowledgments", BookWords.t("acknowledgments"), """
                    <section epub:type="acknowledgments" class="back-page">
                    <h1>%s</h1>
                    %s</section>
                    """.formatted(escape(BookWords.t("acknowledgments")), paragraphs(pages.acknowledgments())), true));
        }
        if (pages.aboutAuthor() != null) {
            String title = pages.aboutAuthorTitle() == null ? author : pages.aboutAuthorTitle();
            String photo = photoSrc == null ? ""
                    : "<p class=\"author-photo\"><img src=\"" + escape(photoSrc) + "\" alt=\"" + escape(author) + "\"/></p>\n";
            back.add(new Page("about-author", title, """
                    <section class="back-page about-author">
                    <h1>%s</h1>
                    %s%s</section>
                    """.formatted(escape(title), photo, paragraphs(pages.aboutAuthor())), true));
        }
        if (pages.colophon() != null) {
            back.add(new Page("colophon", BookWords.t("colophon"), """
                    <section epub:type="colophon" class="colophon">
                    %s</section>
                    """.formatted(paragraphs(pages.colophon())), false));
        }
        return back;
    }

    /** Cada linha com texto vira um parágrafo; linhas em branco só separam. */
    static String paragraphs(String text) {
        StringBuilder html = new StringBuilder();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                html.append("<p>").append(escape(line.strip())).append("</p>\n");
            }
        }
        return html.toString();
    }
}
