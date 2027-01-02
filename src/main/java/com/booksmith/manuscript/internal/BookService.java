package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.text.SlugUtils;
import com.booksmith.manuscript.api.BookLayout;
import com.booksmith.manuscript.api.Publishing;
import com.booksmith.manuscript.api.CoverPdf;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.ImageStorage;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BookService {

    private final BookRepository bookRepository;
    private final ChapterRepository chapterRepository;
    private final ImageStorage imageStorage;
    private final Universes universes;
    private final Clock clock;
    private final JsonMapper jsonMapper;
    /** A biblioteca de ornamentos com IA (opcional nos testes que montam o serviço à mão). */
    private OrnamentService ornaments;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOrnaments(OrnamentService ornaments) {
        this.ornaments = ornaments;
    }

    @Transactional(readOnly = true)
    public Page<BookWithStats> list(UUID ownerId, Pageable pageable) {
        Page<Book> books = bookRepository.findAllByOwnerIdAndDeletedAtIsNull(ownerId, pageable);
        Map<UUID, BookStats> stats = chapterRepository.statsFor(books.map(Book::getId).getContent()).stream()
                .collect(Collectors.toMap(BookStats::bookId, Function.identity()));
        return books.map(book -> new BookWithStats(book, stats.getOrDefault(book.getId(), BookStats.empty(book.getId()))));
    }

    @Transactional(readOnly = true)
    public BookDetail get(UUID ownerId, UUID bookId) {
        Book book = require(ownerId, bookId);
        return new BookDetail(book, chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId),
                layoutOf(book), coverDesignOf(book), coverPdfOf(book), publishingOf(book));
    }

    /** Quantos livros a pessoa tem fora da lixeira (o limite do plano). */
    @Transactional(readOnly = true)
    public long count(UUID ownerId) {
        return bookRepository.countByOwnerIdAndDeletedAtIsNull(ownerId);
    }

    @Transactional
    public Book create(UUID ownerId, BookData data) {
        validate(data);
        Book book = Book.builder()
                .ownerId(ownerId)
                .status(data.status() == null ? BookStatus.DRAFT : data.status())
                .language(data.language() == null ? BookLanguage.DEFAULT : data.language())
                .build();
        apply(book, data);
        book.setAgeRating(requireRating(data.ageRating()));
        // O livro já nasce com os créditos, o "sobre o autor" e o colofão em modelo, para completar
        book.setPages(Manuscripts.BookPages.template(book.getLanguage().tag()));
        if (data.coverDataUrl() != null) {
            book.setCoverUrl(imageStorage.store(ImageCategory.BOOK_COVER, ownerId, data.coverDataUrl()).url());
        }
        // Fichas, notas e imagens do livro moram no caderno dele (o livro nasce avulso), ou no agrupamento que o autor
        // escolheu (universo, série ou coleção)
        if (data.universeId() != null) {
            universes.requireOwned(ownerId, data.universeId());
            book.setUniverseId(data.universeId());
        } else {
            book.setUniverseId(universes.createForBook(ownerId, book.getTitle()));
        }
        return bookRepository.save(book);
    }

    @Transactional
    public Book update(UUID ownerId, UUID bookId, BookData data) {
        validate(data);
        Book book = require(ownerId, bookId);
        apply(book, data);
        if (data.ageRating() != null) {
            book.setAgeRating(requireRating(data.ageRating()));
        }
        if (data.status() != null) {
            book.setStatus(data.status());
        }
        if (data.language() != null) {
            book.setLanguage(data.language());
        }
        if (data.coverDataUrl() != null) {
            String previousCover = book.getCoverUrl();
            book.setCoverUrl(imageStorage.store(ImageCategory.BOOK_COVER, ownerId, data.coverDataUrl()).url());
            imageStorage.delete(previousCover);
        }
        return book;
    }

    /** Só a sinopse (correções da revisão dos textos do livro). */
    @Transactional
    public void replaceSynopsis(UUID ownerId, UUID bookId, String synopsis) {
        require(ownerId, bookId).setSynopsis(synopsis);
    }

    /** Só o "sobre o autor": as outras páginas ficam. */
    @Transactional
    public void replaceAboutAuthor(UUID ownerId, UUID bookId, String aboutAuthor) {
        Book book = require(ownerId, bookId);
        Manuscripts.BookPages p = book.pages();
        book.setPages(new Manuscripts.BookPages(p.credits(), p.dedication(), p.epigraph(), p.epigraphSource(),
                p.acknowledgments(), aboutAuthor, p.aboutAuthorTitle(), p.halfTitle(), p.catalogCard(), p.colophon(),
                p.authorPhotoId()));
    }

    /** Troca as páginas antes e depois da história (créditos, dedicatória...); vazio tira a página do livro. */
    @Transactional
    public Manuscripts.BookPages updatePages(UUID ownerId, UUID bookId, Manuscripts.BookPages pages) {
        Book book = require(ownerId, bookId);
        if (pages.authorPhotoId() != null && (book.getUniverseId() == null
                || universes.imageUrl(book.getUniverseId(), pages.authorPhotoId()).isEmpty())) {
            throw ApiException.unprocessable("author_photo_not_found",
                    "A foto não está na biblioteca do universo do livro.");
        }
        book.setPages(pages);
        return book.pages();
    }

    /** O PDF de capa importado, ou null. */
    public CoverPdf coverPdfOf(Book book) {
        return book.getCoverPdf() == null ? null : jsonMapper.readValue(book.getCoverPdf(), CoverPdf.class);
    }

    /** Livro de páginas (o editor mostra o desenho da página): o infantil, ou no modo páginas. */
    public boolean isPictureBook(Book book) {
        return book.getGenre() == BookGenre.CHILDREN || layoutOf(book).isFixedLayout();
    }

    /** O desenho da capa guardado, ou null se a capa não foi feita no editor. */
    public CoverDesign coverDesignOf(Book book) {
        return book.getCoverDesign() == null ? null : jsonMapper.readValue(book.getCoverDesign(), CoverDesign.class);
    }

    /** As páginas do livro com a organização das que o Booksmith gera no livro ilustrado (para a exportação). */
    public Manuscripts.BookPages pagesOf(Book book) {
        return book.pages().withExtras(storedExtras(book));
    }

    private List<com.booksmith.manuscript.api.ExtraPage> storedExtras(Book book) {
        String json = book.getExtraPages();
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(jsonMapper.readValue(json, com.booksmith.manuscript.api.ExtraPage[].class));
    }

    /** As páginas geradas que o livro tem, na ordem e no lugar escolhidos (as novas no lugar de sempre). */
    @Transactional(readOnly = true)
    public List<com.booksmith.manuscript.api.ExtraPage> extraPages(UUID ownerId, UUID bookId) {
        Book book = require(ownerId, bookId);
        return pagesOf(book).arrangedExtras(chapterIds(bookId));
    }

    /**
     * Troca o lugar e o fundo das páginas geradas do livro ilustrado.
     *
     * @throws ApiException 422 {@code extra_page_invalid} com página repetida ou depois de uma página que não é do
     *                      livro; {@code extra_page_image_not_found} se a ilustração não é da biblioteca do universo
     */
    @Transactional
    public List<com.booksmith.manuscript.api.ExtraPage> updateExtraPages(UUID ownerId, UUID bookId,
                                                                          List<com.booksmith.manuscript.api.ExtraPage> pages) {
        Book book = require(ownerId, bookId);
        List<com.booksmith.manuscript.api.ExtraPage> valid = com.booksmith.manuscript.api.ExtraPage.validated(pages);
        java.util.Set<String> chapters = chapterIds(bookId);
        for (var page : valid) {
            if (page.after() != null && !com.booksmith.manuscript.api.ExtraPage.START.equals(page.after())
                    && !com.booksmith.manuscript.api.ExtraPage.END.equals(page.after())
                    && !com.booksmith.manuscript.api.ExtraPage.FRONT.equals(page.after())
                    && !chapters.contains(page.after().toLowerCase(Locale.ROOT))) {
                throw ApiException.unprocessable("extra_page_invalid", "A página de referência não é deste livro.");
            }
            if (page.imageId() != null && (book.getUniverseId() == null
                    || universes.imageUrl(book.getUniverseId(), UUID.fromString(page.imageId())).isEmpty())) {
                throw ApiException.unprocessable("extra_page_image_not_found",
                        "A ilustração não está na biblioteca do universo do livro.");
            }
        }
        book.setExtraPages(jsonMapper.writeValueAsString(valid));
        return pagesOf(book).arrangedExtras(chapters);
    }

    private java.util.Set<String> chapterIds(UUID bookId) {
        return chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId).stream()
                .map(chapter -> chapter.getId().toString()).collect(Collectors.toSet());
    }

    /** Troca a diagramação do PDF; o que vier nulo volta ao padrão. */
    @Transactional
    public BookLayout updateLayout(UUID ownerId, UUID bookId, BookLayout layout) {
        Book book = require(ownerId, bookId);
        UUID custom = layout.customOrnamentId();
        if (custom != null && (ornaments == null || !ornaments.usable(ownerId, custom))) {
            throw ApiException.unprocessable("layout_invalid", "Ornamento desconhecido.");
        }
        book.setLayout(jsonMapper.writeValueAsString(layout));
        return layout;
    }

    /**
     * Troca o guia de publicação do livro. Edição de fã não tem ISBN: não pode ser vendida (§13.5).
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code publishing_fanfic} com ISBN em fanfic
     */
    @Transactional
    public Publishing updatePublishing(UUID ownerId, UUID bookId, Publishing publishing) {
        Book book = require(ownerId, bookId);
        if (book.getKind() == BookKind.FANFIC && (publishing.isbnPrint() != null || publishing.isbnEbook() != null)) {
            throw ApiException.unprocessable("publishing_fanfic",
                    "Fanfic não tem ISBN: a edição de fã é para ler e compartilhar, não para vender.");
        }
        book.setPublishing(jsonMapper.writeValueAsString(publishing));
        return publishing;
    }

    /** O guia de publicação guardado (sempre válido: só entra pelo {@link #updatePublishing}). */
    public Publishing publishingOf(Book book) {
        String json = book.getPublishing();
        return json == null || "{}".equals(json) ? Publishing.EMPTY : jsonMapper.readValue(json, Publishing.class);
    }

    /** A diagramação guardada no livro (sempre válida: só entra pelo {@link #updateLayout}). */
    public BookLayout layoutOf(Book book) {
        return book.getLayout() == null ? BookLayout.DEFAULT : jsonMapper.readValue(book.getLayout(), BookLayout.class);
    }

    /**
     * Leva o livro para outro universo, para que use os mesmos personagens, lugares e linha do tempo.
     * Se nenhum outro livro usa o universo de onde ele sai, esse universo inteiro é juntado ao de destino
     * (o que o autor já criou vai junto, nada se perde). Se outros livros ainda o usam, só o livro muda.
     */
    @Transactional
    public UniverseMove moveToUniverse(UUID ownerId, UUID bookId, UUID targetUniverseId) {
        Book book = require(ownerId, bookId);
        UUID current = book.getUniverseId();
        universes.requireOwned(ownerId, targetUniverseId);
        if (targetUniverseId.equals(current)) {
            return new UniverseMove(current, false, List.of());
        }
        if (current == null || bookRepository.countByUniverseIdAndIdNotAndDeletedAtIsNull(current, bookId) > 0) {
            book.setUniverseId(targetUniverseId);
            return new UniverseMove(targetUniverseId, false, List.of());
        }
        bookRepository.moveUniverse(current, targetUniverseId); // inclui livros da lixeira desse universo
        book.setUniverseId(targetUniverseId);
        Universes.MergeResult merge = universes.merge(ownerId, current, targetUniverseId);
        return new UniverseMove(targetUniverseId, true, merge.duplicateNames());
    }

    /** Exclusão lógica: o livro some das listas, mas pode ser recuperado pelo suporte. */
    @Transactional
    public void delete(UUID ownerId, UUID bookId) {
        require(ownerId, bookId).setDeletedAt(Instant.now(clock));
    }

    /** Um livro do universo, para o alerta antes de excluir. */
    public record LinkedBook(UUID id, String title) {
    }

    /**
     * Leva o universo para a lixeira. Com livros dele, recusa (409 {@code universe_has_books}, com os livros) a
     * menos que {@code withBooks}: então os livros vão juntos para a lixeira (30 dias, com volta; restaurar um
     * livro traz o universo de volta).
     */
    @Transactional
    public List<LinkedBook> deleteUniverse(UUID ownerId, UUID universeId, boolean withBooks) {
        universes.requireOwned(ownerId, universeId);
        List<Book> books = bookRepository.findAllByOwnerIdAndUniverseIdAndDeletedAtIsNullOrderByCreatedAtAsc(ownerId,
                universeId);
        List<LinkedBook> linked = books.stream().map(b -> new LinkedBook(b.getId(), b.getTitle())).toList();
        if (!books.isEmpty() && !withBooks) {
            throw ApiException.conflict("universe_has_books", books.size() == 1
                    ? "Este universo tem 1 livro. Excluir o universo leva o livro junto para a lixeira."
                    : "Este universo tem %d livros. Excluir o universo leva os livros juntos para a lixeira."
                            .formatted(books.size()),
                    Map.of("books", linked)).withArgs(books.size());
        }
        Instant now = Instant.now(clock);
        books.forEach(book -> book.setDeletedAt(now));
        universes.trash(ownerId, universeId);
        return linked;
    }

    /** A ilustração precisa estar na biblioteca do dono do livro (422 {@code page_image_not_found}). */
    void requireLibraryImage(UUID ownerId, UUID bookId, String imageId) {
        if (imageId == null) {
            return;
        }
        Book book = require(ownerId, bookId);
        UUID id = parseUuid(imageId);
        if (id == null || book.getUniverseId() == null || universes.imageUrl(book.getUniverseId(), id).isEmpty()) {
            throw ApiException.unprocessable("page_image_not_found", "A ilustração não está na sua biblioteca.");
        }
    }

    /** A classificação indicativa que o autor deu ao livro ("L", "10"… "18"). */
    String ageRating(UUID ownerId, UUID bookId) {
        return require(ownerId, bookId).getAgeRating();
    }

    Book require(UUID ownerId, UUID bookId) {
        // Livro de outra pessoa responde 404, não 403: não revela que o id existe
        return bookRepository.findByIdAndOwnerIdAndDeletedAtIsNull(bookId, ownerId)
                .orElseThrow(() -> ApiException.notFound("book_not_found", "Livro não encontrado."));
    }

    /** Faixas da classificação indicativa do livro (as mesmas da Estante). */
    public static final java.util.Set<String> AGE_RATINGS = java.util.Set.of("L", "10", "12", "14", "16", "18");

    /** Só a classificação: os livros de antes da V53 precisam escolher ao abrir. */
    @Transactional
    public Book updateAgeRating(UUID ownerId, UUID bookId, String ageRating) {
        Book book = require(ownerId, bookId);
        book.setAgeRating(requireRating(ageRating));
        return book;
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String requireRating(String ageRating) {
        if (ageRating == null || ageRating.isBlank()) {
            throw ApiException.unprocessable("book_rating_required",
                    "Escolha a classificação indicativa do livro (de Livre a 18 anos).");
        }
        if (!AGE_RATINGS.contains(ageRating)) {
            throw ApiException.unprocessable("book_rating_invalid", "Classificação inválida: use L, 10, 12, 14, 16 ou 18.");
        }
        return ageRating;
    }

    private static void validate(BookData data) {
        com.booksmith.manuscript.api.LiteraryGenres.clean(data.literaryGenres());
        if (data.kind() == BookKind.FANFIC && (data.fandom() == null || data.fandom().isBlank())) {
            throw ApiException.unprocessable("fandom_required", "Informe o fandom (obra original) da fanfic.");
        }
    }

    private static void apply(Book book, BookData data) {
        book.setTitle(data.title().trim());
        book.setSlug(SlugUtils.toSlug(data.title()));
        book.setSynopsis(data.synopsis());
        book.setKind(data.kind());
        book.setFandom(data.kind() == BookKind.FANFIC ? data.fandom().trim() : null);
        if (data.genre() != null) {
            book.setGenre(data.genre());
        }
        if (data.literaryGenres() != null) {
            book.setLiteraryGenres(new java.util.ArrayList<>(com.booksmith.manuscript.api.LiteraryGenres.clean(data.literaryGenres())));
        }
    }

    /** {@code language} nulo: pt-BR na criação, sem alteração na edição. */
    /** {@code universeId}: só na criação; nulo cria o caderno do livro (avulso). */
    /** {@code genre} nulo: ficção na criação, sem alteração na edição. */
    /** {@code ageRating}: obrigatória na criação; nula na edição, sem alteração. */
    /** {@code literaryGenres}: até 3 da lista; nulo na edição, sem alteração. */
    public record BookData(String title, String synopsis, BookKind kind, String fandom, BookStatus status,
                           BookLanguage language,
                           String coverDataUrl, UUID universeId, BookGenre genre, String ageRating,
                           List<String> literaryGenres) {

        public BookData(String title, String synopsis, BookKind kind, String fandom, BookStatus status,
                        BookLanguage language, String coverDataUrl, UUID universeId, BookGenre genre, String ageRating) {
            this(title, synopsis, kind, fandom, status, language, coverDataUrl, universeId, genre, ageRating, null);
        }
    }

    /**
     * @param merged         o universo antigo foi juntado ao novo (o livro era o único dele)
     * @param duplicateNames personagens e lugares com o mesmo nome nos dois universos
     */
    public record UniverseMove(UUID universeId, boolean merged, List<String> duplicateNames) {
    }

    public record BookWithStats(Book book, BookStats stats) {
    }

    /** {@code layout}: a diagramação já lida do JSON guardado. */
    public record BookDetail(Book book, List<Chapter> chapters, BookLayout layout, CoverDesign coverDesign,
                             CoverPdf coverPdf, Publishing publishing) {

        public BookDetail(Book book, List<Chapter> chapters) {
            this(book, chapters, BookLayout.DEFAULT, null, null, Publishing.EMPTY);
        }
    }
}
