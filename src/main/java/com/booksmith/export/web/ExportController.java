package com.booksmith.export.web;

import com.booksmith.export.internal.ExportFormat;
import com.booksmith.export.internal.ExportQuota;
import com.booksmith.export.internal.PdfPreview;
import com.booksmith.export.internal.PrintCheck;
import com.booksmith.export.internal.PrintCover;
import com.booksmith.manuscript.api.BookLayout;
import com.booksmith.export.internal.ExportService;
import com.booksmith.identity.api.AuthenticatedUser;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.billing.api.Entitlements;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Baixar o livro em ePub ou PDF de leitura (§13). Gerado na hora; nada fica guardado no servidor. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class ExportController {

    private final ExportService exportService;
    private final ExportQuota quota;
    private final Entitlements entitlements;
    private final CurrentUser currentUser;

    /**
     * Prévia do PDF página a página, com a diagramação do corpo (ainda não salva). Até 4 páginas por pedido.
     */
    @PostMapping("/books/{bookId}/export/preview")
    PdfPreview.Preview preview(@PathVariable UUID bookId, @RequestBody PreviewRequest request) {
        AuthenticatedUser user = currentUser.get();
        BookLayout layout = request.layout();
        return exportService.preview(user.id(), authorName(user), bookId, layout,
                request.from() == null ? 1 : request.from(), request.count() == null ? 2 : request.count(),
                "ebook".equals(request.target()), Boolean.TRUE.equals(request.thumbs()));
    }

    /** Livro de texto: em que página do PDF começa cada trecho (a tela de organizar), com a diagramação dada. */
    @PostMapping("/books/{bookId}/export/page-map")
    PdfPreview.PageMap pageMap(@PathVariable UUID bookId, @RequestBody PreviewRequest request) {
        AuthenticatedUser user = currentUser.get();
        return exportService.pageMap(user.id(), authorName(user), bookId, request.layout());
    }

    /**
     * As ilustrações para impressão com a diagramação do corpo (salva ou não): tamanho na página e DPI. Gráfica
     * pede 300 DPI.
     */
    @PostMapping("/books/{bookId}/export/print-check")
    PrintCheck.Result printCheck(@PathVariable UUID bookId, @RequestBody PreviewRequest request) {
        AuthenticatedUser user = currentUser.get();
        BookLayout layout = request.layout();
        return exportService.printCheck(user.id(), authorName(user), bookId, layout);
    }

    /** A diagramação (campos soltos, conferidos no {@link BookLayout}) e as páginas pedidas, a partir de 1. */
    record PreviewRequest(String trim, Double fontSize, String leading, String margins, String chapterStyle,
                          String sceneBreak, Double customWidthMm, Double customHeightMm, Boolean bleed,
                          Boolean autoPages, Boolean pageNumbers, Boolean fixedLayout, String font, String pagesImageId,
                          String pagesColor, Boolean spreadSheets, String ornament, String target, Integer from,
                          Integer count, Boolean thumbs) {

        BookLayout layout() {
            return new BookLayout(trim, fontSize, leading, margins, chapterStyle, sceneBreak, customWidthMm,
                    customHeightMm, bleed, autoPages, pageNumbers, fixedLayout, font, pagesImageId, pagesColor,
                    spreadSheets, ornament);
        }
    }

    private static String authorName(AuthenticatedUser user) {
        return user.displayName() == null || user.displayName().isBlank() ? user.username() : user.displayName();
    }

    /** Medidas da capa aberta para gráfica (contracapa + lombada + frente + sangria). */
    @GetMapping("/books/{bookId}/export/print-cover")
    PrintCover.Spec printCoverSpec(@PathVariable UUID bookId, @RequestParam String profile,
                                   @RequestParam(required = false) Double spineMm,
                                   @RequestParam(required = false) Double bleedMm,
                                   @RequestParam(required = false) Double flapMm) {
        AuthenticatedUser user = currentUser.get();
        return exportService.printCoverSpec(user.id(), authorName(user), bookId, profile, spineMm, bleedMm, flapMm);
    }

    /** Modelo da capa em PDF (corte, dobras, área segura e medidas), para fazer a capa fora do app. */
    @GetMapping("/books/{bookId}/export/print-cover/template")
    ResponseEntity<byte[]> printCoverTemplate(@PathVariable UUID bookId, @RequestParam String profile,
                                              @RequestParam(required = false) Double spineMm,
                                              @RequestParam(required = false) Double bleedMm,
                                              @RequestParam(required = false) Double flapMm) {
        AuthenticatedUser user = currentUser.get();
        return attachment(exportService.printCoverTemplate(user.id(), authorName(user), bookId, profile, spineMm,
                bleedMm, flapMm));
    }

    /** PDF da capa aberta, a partir da imagem desenhada no aparelho. Conta no limite diário de PDFs da capa. */
    @PostMapping("/books/{bookId}/export/print-cover")
    ResponseEntity<byte[]> printCover(@PathVariable UUID bookId, @RequestBody PrintCoverRequest request) {
        AuthenticatedUser user = currentUser.get();
        entitlements.requireFeature(user.id(), entitlements.limits(user.id()).print(), "a capa para gráfica");
        ExportQuota.Use use = quota.consumeCoverPdf(user.id());
        try {
            return attachment(exportService.printCover(user.id(), authorName(user), bookId, request.profile(),
                    request.spineMm(), request.bleedMm(), request.flapMm(), request.image(),
                    Boolean.TRUE.equals(request.cmyk())));
        } catch (RuntimeException e) {
            quota.refund(use);
            throw e;
        }
    }

    record PrintCoverRequest(String profile, Double spineMm, Double bleedMm, Double flapMm, String image, Boolean cmyk) {
    }

    /**
     * PDF para gráfica: PDF/X-1a em CMYK (perfil FOGRA39). Conta no limite diário de PDFs, como o PDF de leitura.
     */
    @GetMapping("/books/{bookId}/export/pdfx")
    ResponseEntity<byte[]> exportPrint(@PathVariable UUID bookId) {
        AuthenticatedUser user = currentUser.get();
        entitlements.requireFeature(user.id(), entitlements.limits(user.id()).print(), "o PDF para gráfica");
        ExportQuota.Use use = quota.consumeBookPdf(user.id());
        try {
            return attachment(exportService.exportPrint(user.id(), authorName(user), bookId));
        } catch (RuntimeException e) {
            quota.refund(use);
            throw e;
        }
    }

    /** {@code format}: epub, pdf ou docx. O PDF conta no limite diário (429 {@code pdf_daily_limit}). */
    @GetMapping("/books/{bookId}/export/{format}")
    ResponseEntity<byte[]> export(@PathVariable UUID bookId, @PathVariable String format) {
        AuthenticatedUser user = currentUser.get();
        ExportFormat exportFormat = ExportFormat.fromExtension(format);
        if (exportFormat == ExportFormat.EPUB) {
            entitlements.requireFeature(user.id(), entitlements.limits(user.id()).epub(), "o ePub");
        }
        ExportQuota.Use use = exportFormat == ExportFormat.PDF ? quota.consumeBookPdf(user.id()) : null;
        try {
            return attachment(exportService.export(user.id(), authorName(user), bookId, exportFormat));
        } catch (RuntimeException e) {
            quota.refund(use);
            throw e;
        }
    }

    private static ResponseEntity<byte[]> attachment(ExportService.ExportFile file) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.bytes());
    }
}
