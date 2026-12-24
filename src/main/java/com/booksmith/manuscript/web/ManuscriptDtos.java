package com.booksmith.manuscript.web;

import com.booksmith.manuscript.api.BookLayout;
import com.booksmith.manuscript.api.CoverPdf;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.manuscript.api.PageDesign;
import com.booksmith.manuscript.internal.BookGenre;
import com.booksmith.manuscript.internal.Book;
import com.booksmith.manuscript.internal.CoverDesign;
import com.booksmith.manuscript.internal.BookKind;
import com.booksmith.manuscript.internal.BookLanguage;
import com.booksmith.manuscript.internal.BookService;
import com.booksmith.manuscript.internal.BookStats;
import com.booksmith.manuscript.internal.BookStatus;
import com.booksmith.manuscript.internal.Chapter;
import com.booksmith.manuscript.internal.ChapterService;
import com.booksmith.manuscript.internal.ChapterVersion;
import com.booksmith.manuscript.internal.TrashService;
import com.booksmith.manuscript.internal.TrashedChapter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class ManuscriptDtos {

    private ManuscriptDtos() {
    }

    record BookRequest(
            @NotBlank(message = "Dê um título ao livro.") @Size(max = 200) String title,
            @Size(max = 4000) String synopsis,
            @NotNull(message = "Escolha se é uma história original ou fanfic.") BookKind kind,
            @Size(max = 200) String fandom,
            BookStatus status,
            @Size(max = 10) String language,
            String cover,
            UUID universeId,
            BookGenre genre,
            @Size(max = 3) String ageRating,
            List<String> literaryGenres) {

        BookService.BookData toData() {
            String coverDataUrl = cover != null && cover.startsWith("data:image") ? cover : null;
            BookLanguage bookLanguage = language == null || language.isBlank() ? null : BookLanguage.fromTag(language);
            return new BookService.BookData(title, synopsis, kind, fandom, status, bookLanguage, coverDataUrl, universeId,
                    genre, ageRating, literaryGenres);
        }
    }

    record BookSummary(UUID id, String title, String synopsis, BookKind kind, String fandom, String language,
                       String coverUrl, BookStatus status, UUID universeId, long chapterCount, long wordCount,
                       Instant updatedAt, BookGenre genre, String ageRating, List<String> literaryGenres) {

        static BookSummary from(Book book, BookStats stats) {
            return new BookSummary(book.getId(), book.getTitle(), book.getSynopsis(), book.getKind(),
                    book.getFandom(), book.getLanguage().tag(), book.getCoverUrl(), book.getStatus(), book.getUniverseId(),
                    stats.chapterCount(),
                    stats.wordCount(), book.getUpdatedAt(), book.getGenre(), book.getAgeRating(),
                    List.copyOf(book.getLiteraryGenres()));
        }
    }

    record BookDetailResponse(UUID id, String title, String synopsis, BookKind kind, String fandom,
                              String language, String coverUrl, BookStatus status, UUID universeId, Instant createdAt,
                              Instant updatedAt, List<ChapterSummary> chapters, Manuscripts.BookPages pages,
                              BookLayout layout, CoverDesign coverDesign, CoverPdf coverPdf,
                              com.booksmith.manuscript.api.Publishing publishing, BookGenre genre,
                              boolean pictureBook, String ageRating, List<String> literaryGenres) {

        static BookDetailResponse from(BookService.BookDetail detail) {
            Book book = detail.book();
            return new BookDetailResponse(book.getId(), book.getTitle(), book.getSynopsis(), book.getKind(),
                    book.getFandom(), book.getLanguage().tag(), book.getCoverUrl(), book.getStatus(),
                    book.getUniverseId(), book.getCreatedAt(),
                    book.getUpdatedAt(), detail.chapters().stream().map(ChapterSummary::from).toList(), book.pages(),
                    detail.layout(), detail.coverDesign(), detail.coverPdf(), detail.publishing(), book.getGenre(),
                    book.getGenre() == BookGenre.CHILDREN || detail.layout().isFixedLayout(), book.getAgeRating(),
                    List.copyOf(book.getLiteraryGenres()));
        }
    }

    /** Páginas antes e depois da história; campo vazio ou ausente tira a página do livro. */
    record BookPagesRequest(
            @Size(max = 3000, message = "Os créditos passam de 3.000 caracteres.") String credits,
            @Size(max = 2000, message = "A dedicatória passa de 2.000 caracteres.") String dedication,
            @Size(max = 2000, message = "A epígrafe passa de 2.000 caracteres.") String epigraph,
            @Size(max = 200, message = "O autor da epígrafe passa de 200 caracteres.") String epigraphSource,
            @Size(max = 20000, message = "Os agradecimentos passam de 20.000 caracteres.") String acknowledgments,
            @Size(max = 5000, message = "O \"sobre o autor\" passa de 5.000 caracteres.") String aboutAuthor,
            @Size(max = 80, message = "O título da página sobre você passa de 80 caracteres.") String aboutAuthorTitle,
            Boolean halfTitle,
            @Size(max = 3000, message = "A ficha catalográfica passa de 3.000 caracteres.") String catalogCard,
            @Size(max = 2000, message = "O colofão passa de 2.000 caracteres.") String colophon,
            UUID authorPhotoId) {

        Manuscripts.BookPages toPages() {
            return new Manuscripts.BookPages(credits, dedication, epigraph, epigraphSource, acknowledgments, aboutAuthor,
                    aboutAuthorTitle, halfTitle, catalogCard, colophon, authorPhotoId);
        }
    }

    /**
     * {@code partTitle}: este capítulo abre uma parte do livro (null = continua a anterior); {@code completedAt}:
     * marcado como concluído pelo autor (null = em escrita).
     */
    record ChapterSummary(UUID id, String title, int position, int wordCount, long version, Instant updatedAt,
                          String partTitle, PageDesign page, Instant completedAt, String form, String plan) {

        static ChapterSummary from(Chapter chapter) {
            return new ChapterSummary(chapter.getId(), chapter.getTitle(), chapter.getPosition(),
                    chapter.getWordCount(), chapter.getVersion(), chapter.getUpdatedAt(), chapter.getPartTitle(),
                    ChapterService.pageOf(chapter), chapter.getCompletedAt(), chapter.getForm(), chapter.getPlan());
        }
    }

    /** {@code language}: idioma do livro, para o editor ajustar o corretor ortográfico. */
    /** {@code genre} e {@code page}: no livro infantil, o editor mostra o desenho da página. */
    record ChapterResponse(UUID id, UUID bookId, String title, int position, String language, JsonNode content,
                           int wordCount, String contentHash, long version, Instant updatedAt, BookGenre genre,
                           PageDesign page, boolean pictureBook, String form, String plan) {

        static ChapterResponse from(ChapterService.ChapterWithBook view, JsonMapper mapper) {
            Chapter chapter = view.chapter();
            return new ChapterResponse(chapter.getId(), chapter.getBookId(), chapter.getTitle(),
                    chapter.getPosition(), view.book().getLanguage().tag(), mapper.readTree(chapter.getContent()),
                    chapter.getWordCount(), chapter.getContentHash(), chapter.getVersion(), chapter.getUpdatedAt(),
                    view.book().getGenre(), ChapterService.pageOf(chapter),
                    view.book().getGenre() == BookGenre.CHILDREN
                            || mapper.readTree(view.book().getLayout()).path("fixedLayout").asBoolean(false),
                    chapter.getForm(), chapter.getPlan());
        }
    }

    record SaveResult(long version, int wordCount, String contentHash, Instant updatedAt) {

        static SaveResult from(Chapter chapter) {
            return new SaveResult(chapter.getVersion(), chapter.getWordCount(), chapter.getContentHash(),
                    chapter.getUpdatedAt());
        }
    }

    /** {@code id}: opcional, o id que o app gerou ao criar o capítulo sem internet (ver ChapterService.create). */
    record CreateChapterRequest(@Size(max = 200) String title, UUID id) {
    }

    record RenameChapterRequest(@NotBlank @Size(max = 200) String title) {
    }

    /** @param foreignWords palavras coladas ou aceitas da IA desde o último salvamento (opcional) */
    record SaveContentRequest(@NotNull JsonNode content, Integer foreignWords) {
    }

    record ReorderRequest(@NotEmpty List<@NotNull UUID> chapterIds) {
    }

    // ===== Histórico de versões =====

    record SaveVersionRequest(@Size(max = 120) String label) {
    }

    record VersionSummary(UUID id, long chapterVersion, ChapterVersion.Reason reason, String label, String title,
                          int wordCount, Instant createdAt) {

        static VersionSummary from(ChapterVersion version) {
            return new VersionSummary(version.getId(), version.getChapterVersion(), version.getReason(),
                    version.getLabel(), version.getTitle(), version.getWordCount(), version.getCreatedAt());
        }
    }

    record VersionDetail(UUID id, long chapterVersion, ChapterVersion.Reason reason, String label, String title,
                         int wordCount, Instant createdAt, JsonNode content) {

        static VersionDetail from(ChapterVersion version, JsonMapper mapper) {
            return new VersionDetail(version.getId(), version.getChapterVersion(), version.getReason(),
                    version.getLabel(), version.getTitle(), version.getWordCount(), version.getCreatedAt(),
                    mapper.readTree(version.getContent()));
        }
    }

    // ===== Lixeira =====

    enum TrashItemType { BOOK, CHAPTER }

    /** {@code expiresAt}: quando o item será apagado de vez. */
    record TrashItem(TrashItemType type, UUID id, String title, UUID bookId, String bookTitle, Integer wordCount,
                     Instant deletedAt, Instant expiresAt) {

        static TrashItem from(Book book) {
            return new TrashItem(TrashItemType.BOOK, book.getId(), book.getTitle(), book.getId(), book.getTitle(),
                    null, book.getDeletedAt(), book.getDeletedAt().plus(TrashService.RETENTION));
        }

        static TrashItem from(TrashedChapter chapter) {
            return new TrashItem(TrashItemType.CHAPTER, chapter.id(), chapter.title(), chapter.bookId(),
                    chapter.bookTitle(), chapter.wordCount(), chapter.deletedAt(),
                    chapter.deletedAt().plus(TrashService.RETENTION));
        }
    }
}
