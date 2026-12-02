package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.CoverPdf;
import com.booksmith.media.api.FileScanner;
import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.ImageStorage;
import com.booksmith.media.api.PdfStorage;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;
import java.util.UUID;

/**
 * A capa do livro: a feita no editor (imagem e desenho) ou a importada em PDF (o original fica para a gráfica e a
 * frente vira a imagem de capa). A leitura do que está guardado fica no {@link BookService}.
 */
@Service
@RequiredArgsConstructor
public class BookCovers {

    private static final int MAX_FILE_NAME = 120;

    private final BookService books;
    private final ImageStorage imageStorage;
    private final PdfStorage pdfStorage;
    private final FileScanner fileScanner;
    private final Universes universes;
    private final JsonMapper jsonMapper;

    /**
     * Capa feita no editor: guarda a imagem desenhada no aparelho como a capa do livro (a anterior sai do
     * armazenamento) e o desenho, para editar depois.
     *
     * @param imageDataUrl JPEG ou PNG, os formatos que o ePub e o PDF embutem
     * @throws ApiException 422 {@code cover_image_invalid} com outro formato; {@code cover_image_not_found} se a
     *                      imagem de fundo não é da biblioteca do universo do livro
     */
    @Transactional
    public CoverDesign saveCover(UUID ownerId, UUID bookId, CoverDesign design, String imageDataUrl) {
        Book book = books.require(ownerId, bookId);
        if (imageDataUrl == null
                || !(imageDataUrl.startsWith("data:image/jpeg;") || imageDataUrl.startsWith("data:image/png;"))) {
            throw ApiException.unprocessable("cover_image_invalid", "A capa precisa ser uma imagem JPEG ou PNG.");
        }
        requireLibraryImages(book, design);
        String previous = book.getCoverUrl();
        book.setCoverUrl(imageStorage.store(ImageCategory.BOOK_COVER, ownerId, imageDataUrl).url());
        imageStorage.delete(previous);
        book.setCoverDesign(jsonMapper.writeValueAsString(design));
        // A capa agora é a desenhada aqui: o PDF importado antes deixa de valer (inclusive para a gráfica)
        CoverPdf imported = books.coverPdfOf(book);
        if (imported != null) {
            pdfStorage.delete(imported.url());
            book.setCoverPdf(null);
        }
        return design;
    }

    /**
     * Capa feita fora do app, em PDF: o original fica guardado (para a capa de gráfica) e a frente vira a imagem
     * de capa do livro (app, ePub e PDF). Substitui o PDF anterior.
     *
     * @throws ApiException 422 {@code cover_pdf_invalid}, {@code cover_pdf_protected}, {@code pdf_invalid} ou
     *                      {@code pdf_too_large}
     */
    @Transactional
    public CoverPdf importCoverPdf(UUID ownerId, UUID bookId, String fileName, byte[] pdf) {
        return importCoverPdf(ownerId, bookId, fileName, pdf, null, null, null);
    }

    /**
     * Idem, com as especificações da capa que o autor informou (tudo opcional): o tamanho do livro para o qual a
     * capa foi feita, a lombada e a sangria. Com o tamanho, a frente sai recortada no corte, sem a sangria e sem
     * as marcas de corte; a lombada e a sangria são conferidas contra o tamanho do PDF (422
     * {@code cover_pdf_spec_mismatch} se não fecham).
     */
    @Transactional
    public CoverPdf importCoverPdf(UUID ownerId, UUID bookId, String fileName, byte[] pdf, String trim, Double spineMm,
                                   Double bleedMm) {
        Book book = books.require(ownerId, bookId);
        // Antivírus antes de o PDF ser lido
        fileScanner.requireClean(pdf);
        CoverPdfReader.Result read = CoverPdfReader.read(pdf, books.layoutOf(book),
                new CoverPdfReader.Declared(trim == null || trim.isBlank() ? null
                        : trim.strip().toLowerCase(Locale.ROOT), spineMm, bleedMm));
        String url = pdfStorage.store(ownerId, pdf);
        String previousCover = book.getCoverUrl();
        book.setCoverUrl(imageStorage.store(ImageCategory.BOOK_COVER, ownerId, read.frontImage()).url());
        imageStorage.delete(previousCover);
        CoverPdf previous = books.coverPdfOf(book);
        if (previous != null) {
            pdfStorage.delete(previous.url());
        }
        String name = fileName == null || fileName.isBlank() ? "capa.pdf" : fileName.strip();
        CoverPdf cover = new CoverPdf(url, read.kind(), read.widthMm(), read.heightMm(),
                name.length() > MAX_FILE_NAME ? name.substring(0, MAX_FILE_NAME) : name, read.trim(), read.spineMm(), read.bleedMm(),
                read.marksMm());
        book.setCoverPdf(jsonMapper.writeValueAsString(cover));
        return cover;
    }

    /** Tira o PDF importado (a imagem de capa que veio dele continua). */
    @Transactional
    public void removeCoverPdf(UUID ownerId, UUID bookId) {
        Book book = books.require(ownerId, bookId);
        CoverPdf previous = books.coverPdfOf(book);
        if (previous != null) {
            pdfStorage.delete(previous.url());
            book.setCoverPdf(null);
        }
    }

    /**
     * Guarda só o desenho (texto da contracapa, cores), sem trocar a imagem de capa: usado quando a frente veio
     * de um PDF importado.
     */
    @Transactional
    public CoverDesign saveCoverDesign(UUID ownerId, UUID bookId, CoverDesign design) {
        Book book = books.require(ownerId, bookId);
        requireLibraryImages(book, design);
        book.setCoverDesign(jsonMapper.writeValueAsString(design));
        return design;
    }

    /** As imagens da capa (frente e contracapa) são da biblioteca do universo do livro. */
    private void requireLibraryImages(Book book, CoverDesign design) {
        for (UUID image : new UUID[] {design.imageId(), design.backImageId()}) {
            if (image != null && (book.getUniverseId() == null
                    || universes.imageUrl(book.getUniverseId(), image).isEmpty())) {
                throw ApiException.unprocessable("cover_image_not_found",
                        "A imagem de fundo não está mais na biblioteca do universo.");
            }
        }
    }
}
