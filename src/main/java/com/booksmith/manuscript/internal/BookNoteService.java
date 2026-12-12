package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.BookNotes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * As notas do livro: as que o autor escreve e as respostas da IA sobre o texto, guardadas na hora. Privadas (só o
 * dono do livro vê). Fixadas vêm primeiro; depois as mais novas.
 */
@Service
@Slf4j
public class BookNoteService implements BookNotes {

    static final int MAX_TITLE = 200;
    static final int MAX_BODY = 20_000;
    /** Teto por livro: passou, a nota da IA mais antiga e não fixada sai (as do autor nunca saem sozinhas). */
    static final int MAX_NOTES = 1_000;
    static final Set<String> AI_SOURCES = Set.of(ASK, REVIEW, IDEAS);

    private final JdbcClient jdbc;
    private final BookService books;
    private final Clock clock;

    public BookNoteService(JdbcClient jdbc, BookService books, Clock clock) {
        this.jdbc = jdbc;
        this.books = books;
        this.clock = clock;
    }

    public record Note(UUID id, UUID bookId, String source, String title, String body, UUID chapterId,
                       boolean pinned, Instant createdAt, Instant updatedAt) {
    }

    @Transactional(readOnly = true)
    public List<Note> list(UUID ownerId, UUID bookId) {
        books.require(ownerId, bookId);
        return jdbc.sql("""
                        select id, book_id, source, title, body, chapter_id, pinned, created_at, updated_at
                          from manuscript.book_notes where book_id = :book
                         order by pinned desc, created_at desc
                        """)
                .param("book", bookId).query((rs, row) -> map(rs)).list();
    }

    @Transactional
    public Note create(UUID ownerId, UUID bookId, String title, String body) {
        return create(ownerId, bookId, title, body, null);
    }

    /** @param chapterId o capítulo de onde a nota saiu (a nota continua sendo do livro); precisa ser deste livro */
    @Transactional
    public Note create(UUID ownerId, UUID bookId, String title, String body, UUID chapterId) {
        books.require(ownerId, bookId);
        if (chapterId != null && !jdbc.sql("""
                        select exists(select 1 from manuscript.chapters
                                       where id = :chapter and book_id = :book and deleted_at is null)
                        """).param("chapter", chapterId).param("book", bookId).query(Boolean.class).single()) {
            throw ApiException.notFound("chapter_not_found", "Capítulo não encontrado.");
        }
        UUID id = insert(ownerId, bookId, AUTHOR, title, body, chapterId);
        return get(ownerId, id);
    }

    /** Campos ausentes ficam como estão. */
    @Transactional
    public Note update(UUID ownerId, UUID noteId, String title, String body, Boolean pinned) {
        Note note = get(ownerId, noteId);
        jdbc.sql("""
                        update manuscript.book_notes
                           set title = :title, body = :body, pinned = :pinned, updated_at = :now
                         where id = :id
                        """)
                .param("title", title == null ? note.title() : checkTitle(title))
                .param("body", body == null ? note.body() : checkBody(body))
                .param("pinned", pinned == null ? Boolean.valueOf(note.pinned()) : pinned)
                .param("now", Timestamp.from(Instant.now(clock))).param("id", noteId).update();
        return get(ownerId, noteId);
    }

    @Transactional
    public void delete(UUID ownerId, UUID noteId) {
        get(ownerId, noteId);
        jdbc.sql("delete from manuscript.book_notes where id = :id").param("id", noteId).update();
    }

    /** Apaga de uma vez todas as notas da IA do livro (fixadas também); as do autor ficam. Devolve quantas saíram. */
    @Transactional
    public int deleteAi(UUID ownerId, UUID bookId) {
        books.require(ownerId, bookId);
        return jdbc.sql("delete from manuscript.book_notes where book_id = :book and source <> :author")
                .param("book", bookId).param("author", AUTHOR).update();
    }

    @Override
    @Transactional
    public void saveAi(UUID ownerId, UUID bookId, String source, String title, String body, UUID chapterId) {
        if (!AI_SOURCES.contains(source) || body == null || body.isBlank()) {
            return;
        }
        try {
            books.require(ownerId, bookId);
            String text = body.strip();
            insert(ownerId, bookId, source, title == null ? null : clip(title.strip(), MAX_TITLE),
                    clip(text, MAX_BODY), chapterId);
            prune(bookId);
        } catch (RuntimeException e) {
            // A resposta da IA continua indo para a tela; só não fica guardada
            log.warn("Não deu para guardar a nota da IA ({}) no livro {}: {}", source, bookId, e.getMessage());
        }
    }

    Note get(UUID ownerId, UUID noteId) {
        return jdbc.sql("""
                        select id, book_id, source, title, body, chapter_id, pinned, created_at, updated_at
                          from manuscript.book_notes where id = :id and owner_id = :owner
                        """)
                .param("id", noteId).param("owner", ownerId).query((rs, row) -> map(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("book_note_not_found", "Nota não encontrada."));
    }

    private UUID insert(UUID ownerId, UUID bookId, String source, String title, String body, UUID chapterId) {
        UUID id = UUID.randomUUID();
        String checkedTitle = title == null || title.isBlank() ? null : checkTitle(title);
        String checkedBody = AUTHOR.equals(source) ? checkBody(body) : body;
        if (AUTHOR.equals(source) && count(bookId) >= MAX_NOTES) {
            throw ApiException.unprocessable("too_many_book_notes",
                    "Este livro chegou a %d notas. Apague as que não usa mais.".formatted(MAX_NOTES))
                    .withArgs(MAX_NOTES);
        }
        Timestamp now = Timestamp.from(Instant.now(clock));
        jdbc.sql("""
                        insert into manuscript.book_notes
                               (id, book_id, owner_id, source, title, body, chapter_id, pinned, created_at, updated_at)
                        values (:id, :book, :owner, :source, :title, :body, :chapter, false, :now, :now)
                        """)
                .param("id", id).param("book", bookId).param("owner", ownerId).param("source", source)
                .param("title", checkedTitle).param("body", checkedBody).param("chapter", chapterId)
                .param("now", now).update();
        return id;
    }

    private int count(UUID bookId) {
        return jdbc.sql("select count(*) from manuscript.book_notes where book_id = :book").param("book", bookId)
                .query(Integer.class).single();
    }

    /** Acima do teto, sai a nota da IA mais antiga e não fixada. */
    private void prune(UUID bookId) {
        int extra = count(bookId) - MAX_NOTES;
        if (extra <= 0) {
            return;
        }
        jdbc.sql("""
                        delete from manuscript.book_notes where id in (
                            select id from manuscript.book_notes
                             where book_id = :book and source <> 'author' and not pinned
                             order by created_at asc limit :extra)
                        """)
                .param("book", bookId).param("extra", extra).update();
    }

    private static String checkTitle(String title) {
        String text = title.strip();
        if (text.length() > MAX_TITLE) {
            throw invalid("o título passou de %d caracteres".formatted(MAX_TITLE));
        }
        return text.isEmpty() ? null : text;
    }

    private static String checkBody(String body) {
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw invalid("escreva a nota");
        }
        if (text.length() > MAX_BODY) {
            throw invalid("a nota passou de %d caracteres".formatted(MAX_BODY));
        }
        return text;
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static ApiException invalid(String detail) {
        return ApiException.unprocessable("book_note_invalid", "Nota inválida: " + detail + ".")
                .withArgs(detail);
    }

    private static Note map(ResultSet rs) throws SQLException {
        return new Note(rs.getObject("id", UUID.class), rs.getObject("book_id", UUID.class), rs.getString("source"),
                rs.getString("title"), rs.getString("body"), rs.getObject("chapter_id", UUID.class),
                rs.getBoolean("pinned"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
