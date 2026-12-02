package com.booksmith.export.internal;

import com.booksmith.common.i18n.AppMessages;
import com.booksmith.manuscript.api.BookLayout;
import com.booksmith.media.api.ImageStorage.ImageData;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Conferência das ilustrações para impressão (§4.4 do produto): em que tamanho cada uma sai na página do PDF
 * diagramado e quantos pontos por polegada (DPI) isso dá. Gráfica pede 300 DPI; abaixo disso a imagem sai borrada.
 * Calculado na hora, porque depende da diagramação (tamanho da página e margens), não da imagem.
 *
 * <p>No PDF, a imagem sai no tamanho natural (1 pixel = 1/96 de polegada, como no navegador), limitada à largura
 * do texto e a {@value PdfWriter#ILLUSTRATION_MAX_HEIGHT_MM} mm de altura, sem distorcer.
 */
public final class PrintCheck {

    /** O que as gráficas pedem para imagem impressa. */
    static final int MIN_DPI = 300;

    private static final double MM_PER_INCH = 25.4;

    private PrintCheck() {
    }

    /**
     * Uma ilustração no texto.
     *
     * @param chapter  título do capítulo onde ela está
     * @param caption  legenda (vazia = sem legenda)
     * @param widthPx  largura da imagem em pixels (0 = não deu para ler)
     * @param widthMm  largura na página do PDF, em mm
     * @param dpi      pontos por polegada no tamanho impresso
     * @param printable entra no PDF (WebP não entra: sai só a legenda)
     * @param minWidthPx largura mínima, em pixels, para 300 DPI no mesmo tamanho na página
     * @param ok         sai nítida na impressão: entra no PDF e tem 300 DPI ou mais
     */
    public record Illustration(String imageId, String chapter, String caption, int widthPx, int heightPx, double widthMm,
                        double heightMm, int dpi, boolean printable, int minWidthPx, boolean ok, String size) {

        Illustration(String imageId, String chapter, String caption, int widthPx, int heightPx, double widthMm,
                     double heightMm, int dpi, boolean printable, int minWidthPx, String size) {
            this(imageId, chapter, caption, widthPx, heightPx, widthMm, heightMm, dpi, printable, minWidthPx,
                    printable && dpi >= MIN_DPI, size);
        }
    }

    /**
     * {@code textWidthMm}: largura da área de texto na diagramação, o máximo de uma ilustração. {@code needsBleed}:
     * há ilustração até a borda (ou dupla) e a diagramação está sem sangria: na gráfica, ela sairia com filete branco.
     */
    /**
     * @param pages     livro ilustrado: a conferência das páginas para a gráfica (o que o miolo tem e o que falta)
     * @param pageCount livro ilustrado: quantas páginas o miolo impresso tem
     */
    public record Result(int minDpi, double textWidthMm, List<Illustration> illustrations, boolean needsBleed,
                         List<PageCheck> pages, int pageCount) {

        /**
         * Com o aviso dos campos do modelo que ficaram por completar ("[nome de quem revisou]"): essas linhas não
         * saem no livro.
         */
        Result withPending(com.booksmith.manuscript.api.Manuscripts.BookPages raw) {
            List<String> pending = pendingIn(new String[][] {{t("credits"), raw.credits()},
                    {t("catalog_card"), raw.catalogCard()}, {t("about_author"), raw.aboutAuthor()},
                    {t("colophon"), raw.colophon()}});
            // As opcionais (dedicatória, epígrafe, agradecimentos) não pesam: completar ou apagar
            List<String> optional = pendingIn(new String[][] {{t("dedication"), raw.dedication()},
                    {t("epigraph"), raw.epigraph()}, {t("acknowledgments"), raw.acknowledgments()}});
            String detail = pending.isEmpty() ? t("template_done") : t("template_pending", String.join(", ", pending));
            if (!optional.isEmpty()) {
                detail += " " + t("template_optional", String.join(", ", optional));
            }
            List<PageCheck> checks = new ArrayList<>(pages);
            checks.add(0, new PageCheck("template", t("template_fields"), pending.isEmpty() ? optional.isEmpty() ? "ok"
                    : "info" : "warn", detail));
            return new Result(minDpi, textWidthMm, illustrations, needsBleed, List.copyOf(checks), pageCount);
        }

        private static List<String> pendingIn(String[][] fields) {
            List<String> pending = new ArrayList<>();
            for (String[] field : fields) {
                var lines = com.booksmith.manuscript.api.Manuscripts.BookPages.pending(field[1]);
                if (!lines.isEmpty()) {
                    pending.add(t(lines.size() == 1 ? "lines_one" : "lines_other", field[0], lines.size()));
                }
            }
            return pending;
        }
    }

    /**
     * Um item da conferência para a gráfica.
     *
     * @param status {@code ok} (pronto), {@code warn} (a gráfica ou o registro pedem e falta) ou {@code info}
     *               (opcional, ou como o livro vai sair)
     */
    public record PageCheck(String key, String label, String status, String detail) {
    }

    static Result check(ExportBook book) {
        BookLayout layout = book.layout();
        double maxWidth = PdfWriter.textWidthMm(layout);
        List<Illustration> found = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (ExportBook.Chapter chapter : book.chapters()) {
            List<JsonNode> nodes = new ArrayList<>();
            collect(chapter.document(), nodes);
            for (JsonNode attrs : nodes) {
                String imageId = attrs.get("imageId").stringValue();
                if (!seen.add(chapter.title() + "|" + imageId + "|" + Placement.of(attrs))) {
                    continue;
                }
                JsonNode captionNode = attrs.get("caption");
                String caption = captionNode == null || captionNode.isNull() ? "" : captionNode.stringValue().strip();
                ImageData image = book.illustrations().get(imageId);
                if (image != null) {
                    Illustration measured = measure(imageId, chapter.title(), caption, image, Placement.of(attrs), layout);
                    // No livro ilustrado, o fundo com zoom: a mesma imagem esticada mais, menos DPI
                    JsonNode zoom = attrs.get("zoom");
                    found.add(zoom != null && zoom.isNumber() && zoom.doubleValue() > 0 ? zoomed(measured, zoom.doubleValue()) : measured);
                }
            }
        }
        boolean edge = found.stream().anyMatch(i -> "bleed".equals(i.size()) || "spread".equals(i.size()));
        boolean bleedMissing = edge && !layout.hasBleed();
        if (!book.pictureBook()) {
            return new Result(MIN_DPI, round(maxWidth), List.copyOf(found), bleedMissing, List.of(), 0);
        }
        int pageCount = PictureBookHtml.pageCount(book);
        return new Result(MIN_DPI, round(maxWidth), List.copyOf(found), bleedMissing,
                pictureBookPages(book, found, pageCount), pageCount);
    }

    /** O que o miolo do livro ilustrado precisa ter para a gráfica (no modelo das editoras). */
    static List<PageCheck> pictureBookPages(ExportBook book, List<Illustration> illustrations, int pageCount) {
        var p = book.pages();
        BookLayout layout = book.layout();
        List<PageCheck> checks = new ArrayList<>();
        if (!layout.generatesPages()) {
            checks.add(new PageCheck("autoPages", t("auto_pages"), "info", t("auto_pages_detail")));
        } else {
            checks.add(new PageCheck("cover", t("cover"), book.cover() != null ? "ok" : "info",
                    t(book.cover() != null ? "cover_ok" : "cover_missing")));
            checks.add(new PageCheck("credits", t("credits_label"), present(p.credits()) ? "ok" : "warn",
                    t(present(p.credits()) ? "credits_ok" : "credits_missing")));
            checks.add(new PageCheck("catalogCard", t("catalog_card"), present(p.catalogCard()) ? "ok" : "warn",
                    t(present(p.catalogCard()) ? "catalog_card_ok" : "catalog_card_missing")));
            checks.add(new PageCheck("isbn", t("isbn"), present(p.isbnPrint()) ? "ok" : "warn",
                    t(present(p.isbnPrint()) ? "isbn_ok" : "isbn_missing")));
            checks.add(new PageCheck("titlePage", t("title_page"), "ok", t("title_page_ok")));
            checks.add(new PageCheck("dedication", t("dedication"), present(p.dedication()) ? "ok" : "info",
                    t(present(p.dedication()) ? "own_page" : "optional")));
            checks.add(new PageCheck("acknowledgments", t("acknowledgments"), present(p.acknowledgments()) ? "ok" : "info",
                    t(present(p.acknowledgments()) ? "own_page" : "optional")));
            boolean about = present(p.aboutAuthor());
            checks.add(new PageCheck("aboutAuthor", t("about_author"), about && p.authorPhotoId() != null ? "ok" : "warn",
                    t(!about ? "about_missing" : p.authorPhotoId() == null ? "photo_missing" : "about_ok")));
            checks.add(new PageCheck("colophon", t("colophon_label"), present(p.colophon()) ? "ok" : "info",
                    t(present(p.colophon()) ? "colophon_ok" : "colophon_missing")));
        }
        checks.add(new PageCheck("pageCount", t("page_count"), pageCount % 4 == 0 ? "ok" : "warn",
                pageCount % 4 == 0 ? t("page_count_ok", pageCount) : t("page_count_missing", pageCount, 4 - pageCount % 4)));
        checks.add(new PageCheck("bleed", t("bleed"), layout.hasBleed() ? "ok" : "warn",
                t(layout.hasBleed() ? "bleed_ok" : "bleed_missing")));
        long low = illustrations.stream().filter(i -> !i.ok()).count();
        checks.add(new PageCheck("resolution", t("resolution"), low == 0 ? "ok" : "warn",
                low == 0 ? t("resolution_ok", MIN_DPI) : t(low == 1 ? "resolution_low_one" : "resolution_low_other", low, MIN_DPI)));
        checks.add(new PageCheck("spreads", t("pdf_format"), "info", t(layout.joinsSpreads() ? "spreads" : "single_pages")));
        return checks;
    }

    /** O texto da conferência no idioma da pessoa ({@code i18n/texts*.properties}, {@code server.printCheck.*}). */
    private static String t(String key, Object... args) {
        return AppMessages.current("server.printCheck." + key, args);
    }

    private static boolean present(String text) {
        return text != null && !text.isBlank();
    }

    /**
     * Tamanho na página conforme o lugar escolhido ({@link Placement#fit}): sem lugar, o natural (96 px por
     * polegada) limitado à largura do texto e à altura máxima; até a borda e dupla, o que cobre a página (o DPI conta
     * a imagem inteira, mesmo a parte cortada).
     */
    static Illustration measure(String imageId, String chapter, String caption, ImageData image, Placement placement,
                                BookLayout layout) {
        int[] size = pixels(image.bytes());
        boolean printable = PdfWriter.embeds(image.contentType());
        String where = placement.css();
        if (size[0] == 0 || size[1] == 0) {
            return new Illustration(imageId, chapter, caption, 0, 0, 0, 0, 0, printable, 0, where);
        }
        Placement.Fit fit = placement.fit(size[0], size[1], layout, !caption.isEmpty());
        double widthMm = fit.widthMm();
        double heightMm = fit.heightMm();
        // + 0,001: a imagem no tamanho natural dá 96 exatos, não 95,9999
        int dpi = (int) Math.floor(size[0] / (widthMm / MM_PER_INCH) + 0.001);
        int minWidthPx = (int) Math.ceil(widthMm / MM_PER_INCH * MIN_DPI);
        return new Illustration(imageId, chapter, caption, size[0], size[1], round(widthMm), round(heightMm), dpi,
                printable, minWidthPx, where);
    }

    /** A medida com o zoom do autor: o tamanho na página multiplicado, o DPI dividido. */
    static Illustration zoomed(Illustration i, double zoom) {
        int dpi = (int) Math.floor(i.dpi() / zoom + 0.001);
        return new Illustration(i.imageId(), i.chapter(), i.caption(), i.widthPx(), i.heightPx(), round(i.widthMm() * zoom),
                round(i.heightMm() * zoom), dpi, i.printable(), (int) Math.ceil(i.minWidthPx() * zoom), i.size());
    }

    /** Largura e altura em pixels, lendo só o cabeçalho; {0, 0} se o formato não é lido (ex.: WebP). */
    static int[] pixels(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = input == null ? java.util.Collections.emptyIterator()
                    : ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return new int[] {0, 0};
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                return new int[] {reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            return new int[] {0, 0};
        }
    }

    private static void collect(JsonNode node, List<JsonNode> found) {
        JsonNode attrs = node.get("attrs");
        if ("illustration".equals(BookHtml.type(node))
                && attrs != null && attrs.get("imageId") != null && !attrs.get("imageId").isNull()) {
            found.add(attrs);
        }
        JsonNode content = node.get("content");
        if (content != null) {
            content.forEach(child -> collect(child, found));
        }
    }

    private static double round(double mm) {
        return Math.round(mm * 10) / 10.0;
    }
}
