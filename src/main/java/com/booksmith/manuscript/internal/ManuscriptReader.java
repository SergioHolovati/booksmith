package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.api.Manuscripts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Implementação de {@link Manuscripts}: o texto do livro em blocos, para leitura por outros módulos. */
@Service
@RequiredArgsConstructor
class ManuscriptReader implements Manuscripts {

    private static final java.util.Set<String> TEXT_BLOCKS = java.util.Set.of("paragraph", "heading");

    private final BookService bookService;
    private final BookRepository bookRepository;
    private final ChapterRepository chapterRepository;
    private final ChapterNoteRepository noteRepository;
    private final JsonMapper jsonMapper;
    private final ProofreadService proofreadService;
    private final WritingChallenges challenges;

    @Override
    @Transactional(readOnly = true)
    public String ageRating(UUID ownerId, UUID bookId) {
        return bookService.ageRating(ownerId, bookId);
    }

    @Override
    @Transactional(readOnly = true)
    public BookText bookText(UUID ownerId, UUID bookId) {
        BookService.BookDetail detail = bookService.get(ownerId, bookId);
        List<ChapterText> chapters = new ArrayList<>();
        for (Chapter chapter : detail.chapters()) {
            chapters.add(new ChapterText(chapter.getId(), chapter.getPosition(), chapter.getTitle(),
                    blocks(jsonMapper.readTree(chapter.getContent())), chapter.getForm()));
        }
        Book book = detail.book();
        return new BookText(book.getId(), book.getTitle(), book.getUniverseId(), chapters, book.getGenre().name());
    }

    @Override
    @Transactional(readOnly = true)
    public BookContent bookContent(UUID ownerId, UUID bookId) {
        BookService.BookDetail detail = bookService.get(ownerId, bookId);
        Book book = detail.book();
        List<ChapterContent> chapters = detail.chapters().stream()
                .map(chapter -> new ChapterContent(chapter.getId(), chapter.getPosition(), chapter.getTitle(),
                        chapter.getContent(), chapter.getPartTitle(),
                        bookService.isPictureBook(book) ? ChapterService.pageOf(chapter) : null))
                .toList();
        return new BookContent(book.getId(), book.getTitle(), book.getSynopsis(), book.getLanguage().tag(),
                book.getKind() == BookKind.FANFIC, book.getFandom(), book.getCoverUrl(), book.getUniverseId(), chapters,
                pagesWithIsbn(book, detail.publishing()).withExtras(bookService.pagesOf(book).extras()),
                bookService.layoutOf(book), book.getGenre().name(), List.copyOf(book.getLiteraryGenres()));
    }

    /** Fanfic não tem ISBN; nos outros livros, o do guia de publicação vai para os créditos. */
    private static BookPages pagesWithIsbn(
            Book book, com.booksmith.manuscript.api.Publishing publishing) {
        return book.getKind() == BookKind.FANFIC
                ? book.pages() : book.pages().withIsbn(publishing.isbnPrint(), publishing.isbnEbook());
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<com.booksmith.manuscript.api.CoverPdf> coverPdf(UUID ownerId, UUID bookId) {
        return java.util.Optional.ofNullable(bookService.coverPdfOf(bookService.require(ownerId, bookId)));
    }

    @Override
    @Transactional(readOnly = true)
    public void requireOwned(UUID ownerId, UUID bookId) {
        bookService.require(ownerId, bookId);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<BookBrief> bookBrief(UUID ownerId, UUID bookId) {
        return bookRepository.findByIdAndOwnerIdAndDeletedAtIsNull(bookId, ownerId)
                .map(book -> new BookBrief(book.getId(), book.getTitle(), book.getSynopsis(), book.getUniverseId(),
                        book.getKind() == BookKind.FANFIC, book.getStatus() == BookStatus.COMPLETE,
                        chapterRepository.hasWrittenChapter(book.getId(), COVER_MIN_WORDS)));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<ChapterBrief> chapterBrief(UUID ownerId, UUID bookId, UUID chapterId) {
        if (bookRepository.findByIdAndOwnerIdAndDeletedAtIsNull(bookId, ownerId).isEmpty() || chapterId == null) {
            return java.util.Optional.empty();
        }
        return chapterRepository.findByIdAndDeletedAtIsNull(chapterId)
                .filter(chapter -> chapter.getBookId().equals(bookId))
                .map(chapter -> new ChapterBrief(chapter.getId(), chapter.getTitle(), chapter.getContentText(),
                        chapter.getWordCount(), chapter.getCompletedAt() != null, chapter.ownWords()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> bookIds(UUID ownerId) {
        return bookRepository.findAllByOwnerIdAndDeletedAtIsNull(ownerId,
                        org.springframework.data.domain.Pageable.unpaged()).stream()
                .map(Book::getId)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<BookSummary> booksInUniverse(UUID ownerId, UUID universeId) {
        return bookRepository.findAllByOwnerIdAndUniverseIdAndDeletedAtIsNullOrderByCreatedAtAsc(ownerId, universeId)
                .stream()
                .map(book -> new BookSummary(book.getId(), book.getTitle(), book.getSynopsis()))
                .toList();
    }

    @Override
    public List<String> completedChallenges(UUID ownerId) {
        return challenges.completed(ownerId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChapterPlan> plans(UUID ownerId, UUID bookId) {
        BookService.BookDetail detail = bookService.get(ownerId, bookId);
        List<ChapterPlan> plans = new ArrayList<>();
        int number = 0;
        for (Chapter chapter : detail.chapters()) {
            // A posição guardada começa em 0; para o autor e a IA, capítulo 1, 2…
            plans.add(new ChapterPlan(chapter.getId(), ++number, chapter.getTitle(), chapter.getPlan(),
                    chapter.getWordCount()));
        }
        return plans;
    }

    @Override
    public List<String> openNotes(UUID ownerId, UUID bookId) {
        BookService.BookDetail detail = bookService.get(ownerId, bookId);
        List<String> notes = new ArrayList<>();
        for (Chapter chapter : detail.chapters()) {
            for (ChapterNote note : noteRepository.findAllByChapterIdOrderByCreatedAtAsc(chapter.getId())) {
                if (!note.isResolved() && note.getBody() != null && !note.getBody().isBlank()) {
                    notes.add("Cap. " + chapter.getPosition() + ": " + note.getBody().strip());
                }
            }
        }
        return notes;
    }

    /** Parágrafos e títulos em ordem de leitura, inclusive os de dentro de citações e listas. */
    static List<Block> blocks(JsonNode document) {
        List<Block> blocks = new ArrayList<>();
        collect(document, blocks);
        return blocks;
    }

    private static void collect(JsonNode node, List<Block> blocks) {
        JsonNode type = node.get("type");
        if (type != null && TEXT_BLOCKS.contains(type.stringValue())) {
            StringBuilder text = new StringBuilder();
            JsonNode content = node.get("content");
            if (content != null) {
                for (JsonNode inline : content) {
                    JsonNode value = inline.get("text");
                    if (value == null && inline.get("attrs") != null && inline.get("attrs").get("label") != null) {
                        value = inline.get("attrs").get("label"); // menção: o nome do personagem ou lugar
                    }
                    text.append(value != null ? value.stringValue() : " ");
                }
            }
            JsonNode attrs = node.get("attrs");
            String id = attrs != null && attrs.get("id") != null ? attrs.get("id").stringValue() : null;
            if (!text.isEmpty()) {
                blocks.add(new Block(id, text.toString()));
            }
            return;
        }
        JsonNode content = node.get("content");
        if (content != null) {
            for (JsonNode child : content) {
                collect(child, blocks);
            }
        }
    }

    @Override
    public Map<String, List<TextIssue>> proofread(UUID ownerId, UUID bookId, Map<String, String> texts) {
        List<ProofreadService.BlockText> blocks = texts.entrySet().stream()
                .map(e -> new ProofreadService.BlockText(e.getKey(), e.getValue()))
                .toList();
        Map<String, List<TextIssue>> result = new LinkedHashMap<>();
        for (ProofreadService.BlockIssues block : proofreadService.checkBook(ownerId, bookId, blocks)) {
            result.put(block.id(), block.issues().stream()
                    .map(i -> new TextIssue(i.offset(), i.length(), i.type(), i.message(), i.replacements()))
                    .toList());
        }
        return result;
    }

    @Override
    public void replaceSynopsis(UUID ownerId, UUID bookId, String synopsis) {
        bookService.replaceSynopsis(ownerId, bookId, synopsis);
    }

    @Override
    public void replaceAboutAuthor(UUID ownerId, UUID bookId, String aboutAuthor) {
        bookService.replaceAboutAuthor(ownerId, bookId, aboutAuthor);
    }
}
