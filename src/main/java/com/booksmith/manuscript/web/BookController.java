package com.booksmith.manuscript.web;

import com.booksmith.common.web.PageResponse;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.api.BookLayout;
import com.booksmith.manuscript.api.CoverPdf;
import com.booksmith.manuscript.api.ExtraPage;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.manuscript.internal.BookCovers;
import com.booksmith.manuscript.internal.BookService;
import com.booksmith.manuscript.internal.CoverDesign;
import com.booksmith.manuscript.web.ManuscriptDtos.BookDetailResponse;
import com.booksmith.manuscript.web.ManuscriptDtos.BookPagesRequest;
import com.booksmith.manuscript.web.ManuscriptDtos.BookRequest;
import com.booksmith.manuscript.web.ManuscriptDtos.BookSummary;
import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.PlanLimits;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/books")
@RequiredArgsConstructor
class BookController {

    private static final int MAX_PAGE_SIZE = 50;

    private final BookService bookService;
    private final BookCovers bookCovers;
    private final CurrentUser currentUser;
    private final Entitlements entitlements;

    @GetMapping
    PageResponse<BookSummary> list(@RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "12") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "updatedAt"));
        return PageResponse.from(bookService.list(currentUser.id(), pageable)
                .map(b -> BookSummary.from(b.book(), b.stats())));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    BookDetailResponse create(@RequestBody @Valid BookRequest request) {
        var userId = currentUser.id();
        entitlements.requireRoom(userId, bookService.count(userId), entitlements.limits(userId).books(),
                PlanLimits.MAX_BOOKS, "livros");
        var book = bookService.create(userId, request.toData());
        return BookDetailResponse.from(new BookService.BookDetail(book, java.util.List.of()));
    }

    @GetMapping("/{bookId}")
    BookDetailResponse get(@PathVariable UUID bookId) {
        return BookDetailResponse.from(bookService.get(currentUser.id(), bookId));
    }

    @PutMapping("/{bookId}")
    BookDetailResponse update(@PathVariable UUID bookId, @RequestBody @Valid BookRequest request) {
        bookService.update(currentUser.id(), bookId, request.toData());
        return BookDetailResponse.from(bookService.get(currentUser.id(), bookId));
    }

    /** Créditos, dedicatória, epígrafe, agradecimentos e "sobre o autor" (saem no livro baixado). */
    @PutMapping("/{bookId}/pages")
    Manuscripts.BookPages updatePages(@PathVariable UUID bookId, @RequestBody @Valid BookPagesRequest request) {
        return bookService.updatePages(currentUser.id(), bookId, request.toPages());
    }

    /**
     * Livro ilustrado: as páginas que o Booksmith gera (folha de rosto, créditos, dedicatória, sobre o autor…) que o
     * livro tem, na ordem, com o lugar entre as páginas da história e o fundo de cada uma.
     */
    @GetMapping("/{bookId}/extra-pages")
    java.util.List<ExtraPage> extraPages(@PathVariable UUID bookId) {
        return bookService.extraPages(currentUser.id(), bookId);
    }

    /** Troca o lugar e o fundo das páginas geradas (a lista inteira, na ordem). */
    @PutMapping("/{bookId}/extra-pages")
    java.util.List<ExtraPage> updateExtraPages(@PathVariable UUID bookId,
                                               @RequestBody java.util.List<ExtraPageRequest> request) {
        // Validado aqui (e não na leitura do JSON): valor fora do formato é 422, com a mensagem
        return bookService.updateExtraPages(currentUser.id(), bookId, request == null ? java.util.List.of()
                : request.stream().map(ExtraPageRequest::toPage).toList());
    }

    record ExtraPageRequest(String key, String after, String imageId, String color, String id, Boolean bleed) {
        ExtraPage toPage() {
            return new ExtraPage(key, after, imageId, color, id, bleed);
        }
    }

    /** Capa feita no editor do app: a imagem desenhada vira a capa do livro e o desenho fica guardado. */
    @PutMapping("/{bookId}/cover")
    CoverResponse saveCover(@PathVariable UUID bookId, @RequestBody CoverRequest request) {
        var design = bookCovers.saveCover(currentUser.id(), bookId, request.toDesign(), request.image());
        return new CoverResponse(bookService.get(currentUser.id(), bookId).book().getCoverUrl(), design);
    }

    /** Campos soltos, conferidos no {@link CoverDesign} (422 {@code cover_design_invalid}), fora do Jackson. */
    record CoverRequest(String template, String backgroundColor, UUID imageId, Integer shade, String title,
                        String subtitle, String author, String font, String titleSize, String textColor,
                        String accentColor, String backText, UUID backImageId, Integer backShade, Boolean backPhoto,
                        String backBio, Boolean barcode, String flapText, Boolean frontText, String image) {

        CoverDesign toDesign() {
            return new CoverDesign(template, backgroundColor, imageId, shade, title, subtitle, author, font, titleSize,
                    textColor, accentColor, backText, backImageId, backShade, backPhoto, backBio, barcode, flapText, frontText);
        }
    }

    record CoverResponse(String coverUrl, CoverDesign design) {
    }

    /** Capa feita fora do app, em PDF (só a frente ou a capa aberta). A frente vira a capa do livro. */
    @PostMapping(value = "/{bookId}/cover/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CoverPdfResponse importCoverPdf(@PathVariable UUID bookId, @RequestParam("file") MultipartFile file,
                                    @RequestParam(required = false) String trim,
                                    @RequestParam(required = false) Double spineMm,
                                    @RequestParam(required = false) Double bleedMm)
            throws java.io.IOException {
        // O limite geral de envio é maior (livro pronto em PDF); a capa continua até 15 MB, conferida antes de ler
        if (file.getSize() > 15L * 1024 * 1024) {
            throw new com.booksmith.common.error.ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large",
                    "O PDF da capa passa de 15 MB.");
        }
        var cover = bookCovers.importCoverPdf(currentUser.id(), bookId, file.getOriginalFilename(), file.getBytes(),
                trim, spineMm, bleedMm);
        return new CoverPdfResponse(bookService.get(currentUser.id(), bookId).book().getCoverUrl(), cover);
    }

    @DeleteMapping("/{bookId}/cover/pdf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeCoverPdf(@PathVariable UUID bookId) {
        bookCovers.removeCoverPdf(currentUser.id(), bookId);
    }

    /** Só o desenho (contracapa, cores), sem trocar a imagem de capa. */
    @PutMapping("/{bookId}/cover/design")
    CoverDesign saveCoverDesign(@PathVariable UUID bookId, @RequestBody CoverRequest request) {
        return bookCovers.saveCoverDesign(currentUser.id(), bookId, request.toDesign());
    }

    record CoverPdfResponse(String coverUrl, CoverPdf coverPdf) {
    }

    /** {@code ageRating}: L, 10, 12, 14, 16 ou 18. */
    record AgeRatingRequest(String ageRating) {
    }

    /** Só a classificação indicativa (os livros criados antes dela precisam escolher). */
    @PutMapping("/{bookId}/age-rating")
    BookDetailResponse updateAgeRating(@PathVariable UUID bookId, @RequestBody AgeRatingRequest request) {
        bookService.updateAgeRating(currentUser.id(), bookId, request.ageRating());
        return BookDetailResponse.from(bookService.get(currentUser.id(), bookId));
    }

    /** Diagramação do PDF: tamanho, letra, entrelinha, margens, abertura de capítulo e quebra de cena. */
    @PutMapping("/{bookId}/layout")
    BookLayout updateLayout(@PathVariable UUID bookId, @RequestBody LayoutRequest request) {
        return bookService.updateLayout(currentUser.id(), bookId, request.toLayout());
    }

    /** O guia de publicação: destino, ISBNs, palavras-chave e passos feitos (422 {@code publishing_invalid}). */
    @PutMapping("/{bookId}/publishing")
    com.booksmith.manuscript.api.Publishing updatePublishing(@PathVariable UUID bookId,
                                                             @RequestBody PublishingRequest request) {
        return bookService.updatePublishing(currentUser.id(), bookId, request.toPublishing());
    }

    /** Recebido solto e conferido no {@link com.booksmith.manuscript.api.Publishing}, fora do Jackson. */
    record PublishingRequest(String destination, String isbnPrint, String isbnEbook, java.util.List<String> keywords,
                             java.util.Set<String> done) {

        com.booksmith.manuscript.api.Publishing toPublishing() {
            return new com.booksmith.manuscript.api.Publishing(destination, isbnPrint, isbnEbook, keywords, done);
        }
    }

    /** Recebido solto e conferido no {@link BookLayout} (422 {@code layout_invalid}), fora do Jackson. */
    record LayoutRequest(String trim, Double fontSize, String leading, String margins, String chapterStyle,
                         String sceneBreak, Double customWidthMm, Double customHeightMm, Boolean bleed,
                         Boolean autoPages, Boolean pageNumbers, Boolean fixedLayout, String font,
                         String pagesImageId, String pagesColor, Boolean spreadSheets, String ornament) {

        BookLayout toLayout() {
            return new BookLayout(trim, fontSize, leading, margins, chapterStyle, sceneBreak, customWidthMm,
                    customHeightMm, bleed, autoPages, pageNumbers, fixedLayout, font, pagesImageId, pagesColor,
                    spreadSheets, ornament);
        }
    }

    /** Entrar no universo de outro livro (série): ver {@link BookService#moveToUniverse}. */
    @PutMapping("/{bookId}/universe")
    BookService.UniverseMove moveToUniverse(@PathVariable UUID bookId,
                                            @RequestBody @Valid MoveToUniverseRequest request) {
        return bookService.moveToUniverse(currentUser.id(), bookId, request.universeId());
    }

    record MoveToUniverseRequest(
            @NotNull(message = "Escolha o universo.") UUID universeId) {
    }

    @DeleteMapping("/{bookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID bookId) {
        bookService.delete(currentUser.id(), bookId);
    }
}
