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
    /** Plot em aberto: ponta solta ou contradição de propósito, que a IA não aponta como furo. */
    static final String PLOT_OPEN = "open";
    /** Plot resolvido: volta a valer na avaliação da IA. */
    static final String PLOT_RESOLVED = "resolved";
    /** No pedido: tira a marca de plot (vira nota comum). */
    static final String PLOT_NONE = "none";
    static final int MAX_PLOTS_IN_MATERIAL = 60;

    private final JdbcClient jdbc;
    private final BookService books;
    private final Clock clock;

    public BookNoteService(JdbcClient jdbc, BookService books, Clock clock) {
        this.jdbc = jdbc;
        this.books = books;
        this.clock = clock;
    }

    public record Note(UUID id, UUID bookId, String source, String title, String body, UUID chapterId,
                       boolean pinned, String plot, Instant createdAt, Instant updatedAt) {
    }

    @Transactional(readOnly = true)
    public List<Note> list(UUID ownerId, UUID bookId) {
        books.require(ownerId, bookId);
        return jdbc.sql("""
                        select id, book_id, source, title, body, chapter_id, pinned, plot, created_at, updated_at
                          from manuscript.book_notes where book_id = :book
                         order by pinned desc, created_at desc
                        """)
                .param("book", bookId).query((rs, row) -> map(rs)).list();
    }

    @Transactional
    public Note create(UUID ownerId, UUID bookId, String title, String body) {
        return create(ownerId, bookId, title, body, null, null);
    }

    @Transactional
    public Note create(UUID ownerId, UUID bookId, String title, String body, UUID chapterId) {
        return create(ownerId, bookId, title, body, chapterId, null);
    }

    /**
     * @param chapterId o capítulo de onde a nota saiu (a nota continua sendo do livro); precisa ser deste livro
     * @param plot      {@code open}, {@code resolved} ou nulo (nota comum)
     */
    @Transactional
    public Note create(UUID ownerId, UUID bookId, String title, String body, UUID chapterId, String plot) {
        String checkedPlot = checkPlot(plot);
        books.require(ownerId, bookId);
        if (chapterId != null && !jdbc.sql("""
                        select exists(select 1 from manuscript.chapters
                                       where id = :chapter and book_id = :book and deleted_at is null)
                        """).param("chapter", chapterId).param("book", bookId).query(Boolean.class).single()) {
            throw ApiException.notFound("chapter_not_found", "Capítulo não encontrado.");
        }
        UUID id = insert(ownerId, bookId, AUTHOR, title, body, chapterId);
        if (checkedPlot != null) {
            jdbc.sql("update manuscript.book_notes set plot = :plot where id = :id")
                    .param("plot", checkedPlot).param("id", id).update();
        }
        return get(ownerId, id);
    }

    @Transactional
    public Note update(UUID ownerId, UUID noteId, String title, String body, Boolean pinned) {
        return update(ownerId, noteId, title, body, pinned, null);
    }

    /** Campos ausentes ficam como estão. {@code plot}: {@code open}, {@code resolved} ou {@code none} (tira a marca). */
    @Transactional
    public Note update(UUID ownerId, UUID noteId, String title, String body, Boolean pinned, String plot) {
        Note note = get(ownerId, noteId);
        String newPlot = plot == null ? note.plot() : PLOT_NONE.equals(plot) ? null : checkPlot(plot);
        jdbc.sql("""
                        update manuscript.book_notes
                           set title = :title, body = :body, pinned = :pinned, plot = :plot, updated_at = :now
                         where id = :id
                        """)
                .param("plot", newPlot)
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

    /**
     * Os plots em aberto do livro, para o material da IA: "Cap. N: título — texto" (o capítulo quando a nota saiu de
     * um). Só os do dono; os mais novos primeiro, até {@link #MAX_PLOTS_IN_MATERIAL}.
     */
    @Override
    @Transactional(readOnly = true)
    public List<String> openPlots(UUID ownerId, UUID bookId) {
        return jdbc.sql("""
                        select n.title, n.body, c.position
                          from manuscript.book_notes n
                          left join manuscript.chapters c on c.id = n.chapter_id and c.deleted_at is null
                         where n.book_id = :book and n.owner_id = :owner and n.plot = 'open'
                         order by n.created_at desc limit :max
                        """)
                .param("book", bookId).param("owner", ownerId).param("max", MAX_PLOTS_IN_MATERIAL)
                .query((rs, row) -> {
                    Integer position = (Integer) rs.getObject("position");
                    String title = rs.getString("title");
                    String text = clip(rs.getString("body").strip().replaceAll("\\s+", " "), 600);
                    return (position == null ? "" : "Cap. " + position + ": ")
                            + (title == null || title.isBlank() ? "" : title.strip() + " — ") + text;
                }).list();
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
                        select id, book_id, source, title, body, chapter_id, pinned, plot, created_at, updated_at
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

    private static String checkPlot(String plot) {
        if (plot == null || plot.isBlank()) {
            return null;
        }
        if (!PLOT_OPEN.equals(plot) && !PLOT_RESOLVED.equals(plot)) {
            throw invalid("o plot precisa ser em aberto ou resolvido");
        }
        return plot;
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
                rs.getBoolean("pinned"), rs.getString("plot"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
