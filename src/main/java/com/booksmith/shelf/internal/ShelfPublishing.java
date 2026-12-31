package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.export.api.ReadingHtml;
import com.booksmith.manuscript.api.Manuscripts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * O lado do autor: publicar o livro na Estante (inteiro ou capítulo a capítulo), atualizar a ficha, republicar e
 * tirar do ar. Cada publicação tira uma cópia do capítulo em HTML (gerado aqui, a partir do documento do editor);
 * mexer no rascunho depois não muda o que os leitores veem até republicar.
 */
@Slf4j
@Service
public class ShelfPublishing {

    private static final String SLUG_CHARS = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Manuscripts manuscripts;
    private final com.booksmith.identity.api.UserDirectory users;
    private final ShelfNotifier notifier;
    private final com.booksmith.universe.api.Universes universes;
    private final ReadingHtml readingHtml;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    private final ShelfRatingCheck ratingCheck;
    private final ShelfPlagiarism plagiarism;
    private final ShelfGlossary glossary;
    private final ShelfSales sales;

    private org.springframework.context.ApplicationEventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    ShelfPublishing(JdbcClient jdbc, Manuscripts manuscripts, com.booksmith.identity.api.UserDirectory users,
                    ReadingHtml readingHtml, JsonMapper jsonMapper, Clock clock, ShelfNotifier notifier,
                    com.booksmith.universe.api.Universes universes, ShelfRatingCheck ratingCheck,
                    ShelfPlagiarism plagiarism, ShelfGlossary glossary, ShelfSales sales) {
        this.plagiarism = plagiarism;
        this.sales = sales;
        this.glossary = glossary;
        this.ratingCheck = ratingCheck;
        this.notifier = notifier;
        this.universes = universes;
        this.jdbc = jdbc;
        this.manuscripts = manuscripts;
        this.users = users;
        this.readingHtml = readingHtml;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * A ficha que o autor escolhe. {@code chapterIds}: os capítulos a publicar ou republicar agora (null = todos);
     * os que já estavam publicados e não vieram continuam como estavam. {@code contestRating}: a revisão automática
     * indicou uma classificação maior e o autor discorda; publica com a indicada e pede a revisão da equipe.
     */
    public record Request(String rating, List<String> warnings, List<String> tags, String aiUse, String status,
                          String visibility, List<UUID> chapterIds, Boolean contestRating) {

        public Request(String rating, List<String> warnings, List<String> tags, String aiUse, String status,
                       String visibility, List<UUID> chapterIds) {
            this(rating, warnings, tags, aiUse, status, visibility, chapterIds, null);
        }
    }

    /** Como a obra está na Estante, para o painel do autor. */
    public record Publication(UUID workId, String slug, String rating, List<String> warnings, List<String> tags,
                              String aiUse, String status, String visibility, Instant publishedAt, Instant updatedAt,
                              Instant removedAt, String removedReason, List<PublishedChapter> chapters) {
    }

    public record PublishedChapter(UUID chapterId, int position, String title, int words, int edition,
                                   Instant updatedAt) {
    }

    @Transactional(readOnly = true)
    public Optional<Publication> publication(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        return work(bookId).map(this::publication);
    }

    @Transactional
    public Publication publish(UUID ownerId, UUID bookId, Request request) {
        Manuscripts.BookContent book = manuscripts.bookContent(ownerId, bookId);
        if (users.publicName(ownerId).isEmpty()) {
            throw ApiException.unprocessable("shelf_pen_name_required",
                    "Antes de publicar, crie seu nome de autor em Perfil > Perfil de autor. É ele que aparece na Estante.");
        }
        if (book.pictureBook()) {
            throw ApiException.unprocessable("shelf_picture_book",
                    "Livros de páginas ilustradas (infantil ou PDF importado) ainda não podem ir para a Estante.");
        }
        String rating = ShelfRules.rating(request.rating());
        String bookRating = manuscripts.ageRating(ownerId, bookId);
        if (bookRating != null && ShelfRules.RATINGS.contains(bookRating) && !ShelfRules.allowed(bookRating, rating)) {
            throw ApiException.unprocessable("shelf_rating_below_book",
                    "A classificação na Estante não pode ser menor que a do livro (" + bookRating + ").");
        }
        if ("18".equals(rating)) {
            requireVerifiedAdult(ownerId);
        }
        List<String> warnings = ShelfRules.warnings(request.warnings());
        List<String> tags = ShelfRules.tags(request.tags());
        String aiUse = ShelfRules.require(request.aiUse(), ShelfRules.AI_USES, "ai_use");
        String status = ShelfRules.require(request.status(), ShelfRules.STATUSES, "status");
        String visibility = ShelfRules.require(request.visibility(), ShelfRules.VISIBILITIES, "visibility");

        List<Manuscripts.ChapterContent> chosen = chosen(book, request.chapterIds());
        Instant now = Instant.now(clock);
        Optional<WorkRow> existing = work(bookId);
        if (existing.isPresent() && existing.get().removedAt() != null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "shelf_removed",
                    "Esta obra foi tirada da Estante pela moderação: " + existing.get().removedReason()).withMessageKey("shelf_removed.2");
        }
        UUID workId = existing.map(WorkRow::id).orElseGet(UUID::randomUUID);
        if (existing.isEmpty()) {
            jdbc.sql("""
                            insert into shelf.works (id, book_id, owner_id, slug, title, synopsis, cover_url, genre, fanfic,
                                                     fandom, literary_genres, language, rating, warnings, tags, ai_use,
                                                     status, visibility, published_at, updated_at, ornament)
                            values (:id, :book, :owner, :slug, :title, :synopsis, :cover, :genre, :fanfic, :fandom,
                                    :literaryGenres, :language, :rating, :warnings, :tags, :aiUse, :status, :visibility, :now, :now,
                                    :ornament)
                            """)
                    .param("id", workId).param("book", bookId).param("owner", ownerId).param("slug", newSlug(book.title()))
                    .params(bookFields(book))
                    .param("rating", rating).param("warnings", warnings.toArray(String[]::new))
                    .param("tags", tags.toArray(String[]::new)).param("aiUse", aiUse).param("status", status)
                    .param("visibility", visibility).param("now", java.sql.Timestamp.from(now))
                    .update();
        } else {
            jdbc.sql("""
                            update shelf.works set title = :title, synopsis = :synopsis, cover_url = :cover, genre = :genre,
                                   fanfic = :fanfic, fandom = :fandom, literary_genres = :literaryGenres,
                                   language = :language, rating = :rating,
                                   warnings = :warnings, tags = :tags, ai_use = :aiUse, status = :status,
                                   visibility = :visibility, updated_at = :now, ornament = :ornament
                             where id = :id
                            """)
                    .param("id", workId).params(bookFields(book))
                    .param("rating", rating).param("warnings", warnings.toArray(String[]::new))
                    .param("tags", tags.toArray(String[]::new)).param("aiUse", aiUse).param("status", status)
                    .param("visibility", visibility).param("now", java.sql.Timestamp.from(now))
                    .update();
        }
        Set<UUID> before = new HashSet<>(publishedSources(workId));
        java.util.function.Function<String, String> images = imageSource(book.universeId());
        for (Manuscripts.ChapterContent chapter : chosen) {
            String html = publishChapter(workId, chapter, now, images, ("POETRY".equals(book.genre()) || "CORDEL".equals(book.genre())));
            checkPlagiarism(ownerId, workId, chapter, html);
        }
        // Publicado agora (à mão ou pelo agendamento): sai da agenda
        jdbc.sql("delete from shelf.scheduled_chapters where work_id = :work and source_chapter_id in (:ids)")
                .param("work", workId).param("ids", chosen.stream().map(Manuscripts.ChapterContent::chapterId).toList())
                .update();
        glossary.rebuild(workId, book.universeId());
        checkRating(ownerId, workId, book.title(), rating, warnings, Boolean.TRUE.equals(request.contestRating()));
        announce(ownerId, workId, book.title(), before);
        log.info("Obra publicada/atualizada na Estante: workId {} ({} capítulos agora)", workId, chosen.size());
        return publication(work(bookId).orElseThrow());
    }

    /**
     * Confere a classificação pela revisão automática. 18 → recusa ({@code shelf_adult_content}). Abaixo da indicada →
     * recusa com a faixa e os motivos ({@code shelf_rating_too_low}), a não ser que o autor conteste: aí a obra vai
     * com a indicada e a equipe recebe o pedido de revisão. Os avisos indicados entram na obra. Recusar desfaz a
     * publicação inteira (a conferência fica guardada).
     */
    private void checkRating(UUID ownerId, UUID workId, String title, String declared, List<String> declaredWarnings,
                             boolean contest) {
        java.sql.Timestamp reviewedAt = jdbc.sql("select rating_reviewed_at from shelf.works where id = :id")
                .param("id", workId).query(java.sql.Timestamp.class).optional().orElse(null);
        ShelfRatingCheck.Outcome outcome = ratingCheck.check(workId, title, reviewedAt);
        String required = outcome.required();
        if ("BLOCKED".equals(required)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "shelf_prohibited_content",
                    "A revisão automática encontrou conteúdo que a Estante não aceita em nenhuma faixa: cena sexual "
                            + "descrita (mesmo insinuada) ou sexualização de menor de idade. Deixe a cena só sugerida.",
                    Map.of("reasons", outcome.reasons()));
        }
        if ("18".equals(required) && contest) {
            requireVerifiedAdult(ownerId);
        }
        if (ShelfRatingCheck.ORDER.indexOf(required) > ShelfRatingCheck.ORDER.indexOf(declared)) {
            if (!contest) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "shelf_rating_too_low",
                        "A revisão automática indicou a classificação %s anos para esta obra.".formatted(required),
                        Map.of("suggestedRating", required, "reasons", outcome.reasons(), "warnings", outcome.warnings())).withArgs(required);
            }
            jdbc.sql("update shelf.works set rating = :rating where id = :id")
                    .param("rating", required).param("id", workId).update();
            jdbc.sql("""
                            insert into shelf.reports (id, target_type, target_id, reporter_id, reason, details)
                            values (:id, 'work', :work, :owner, 'rating', :details)
                            on conflict (target_type, target_id, reporter_id) do update
                               set reason = 'rating', details = excluded.details, status = 'open', created_at = now(),
                                   resolved_at = null, resolved_by = null
                            """)
                    .param("id", UUID.randomUUID()).param("work", workId).param("owner", ownerId)
                    .param("details", ("O autor pede %s; a revisão automática indicou %s. %s")
                            .formatted(declared, required, String.join(" ", outcome.reasons())))
                    .update();
            log.info("Classificação contestada pelo autor: workId {} ({} -> {})", workId, declared, required);
        }
        List<String> missing = outcome.warnings().stream().filter(w -> !declaredWarnings.contains(w)).toList();
        if (!missing.isEmpty()) {
            jdbc.sql("update shelf.works set warnings = (select array(select distinct unnest(warnings || :extra))) where id = :id")
                    .param("extra", missing.toArray(String[]::new)).param("id", workId).update();
        }
    }

    /** Obra 18+ só de quem tem 18 anos ou mais com a idade confirmada pelo CPF. */
    private void requireVerifiedAdult(UUID ownerId) {
        if (users.age(ownerId).orElse(0) < 18 || !users.ageVerified(ownerId)) {
            throw ApiException.unprocessable("shelf_adult_author_unverified",
                    "Obras 18+ só podem ser publicadas por maiores de 18 anos com a idade confirmada pelo CPF.");
        }
    }

    /** Os capítulos que entraram agora (não os republicados) viram aviso para quem segue o autor. */
    private void announce(UUID ownerId, UUID workId, String title, Set<UUID> before) {
        List<UUID> sources = publishedSources(workId);
        int first = -1;
        int count = 0;
        for (int i = 0; i < sources.size(); i++) {
            if (!before.contains(sources.get(i))) {
                count++;
                first = first < 0 ? i : first;
            }
        }
        if (count == 0) {
            return;
        }
        WorkRow work = work(bookIdOf(workId)).orElseThrow();
        String chapterTitle = jdbc.sql("select title from shelf.chapters where work_id = :work and source_chapter_id = :source")
                .param("work", workId).param("source", sources.get(first)).query(String.class).single();
        notifier.chaptersAdded(ownerId, new ShelfNotifier.NewChapters(workId, work.slug(), title,
                users.publicName(ownerId).orElse("Autor"), first + 1, chapterTitle, count));
    }

    private List<UUID> publishedSources(UUID workId) {
        return jdbc.sql("select source_chapter_id from shelf.chapters where work_id = :work order by position")
                .param("work", workId).query(UUID.class).list();
    }

    private UUID bookIdOf(UUID workId) {
        return jdbc.sql("select book_id from shelf.works where id = :id").param("id", workId).query(UUID.class).single();
    }

    /**
     * Agendamento: publica os capítulos da vez com a ficha atual da obra (classificação, avisos, etiquetas). Passa pelas
     * mesmas conferências da publicação à mão; recusa lança a mesma {@link ApiException}.
     */
    @Transactional
    public void release(UUID ownerId, UUID bookId, List<UUID> chapterIds) {
        WorkRow work = work(bookId).orElseThrow(ShelfPublishing::notPublished);
        publish(ownerId, bookId, new Request(work.rating(), work.warnings(), work.tags(), work.aiUse(), work.status(),
                work.visibility(), chapterIds, null));
    }

    /** Tira a obra inteira da Estante: comentários, curtidas e o lugar nas bibliotecas vão junto. */
    @Transactional
    public void unpublish(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        WorkRow work = work(bookId).orElseThrow(ShelfPublishing::notPublished);
        if (work.removedAt() != null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "shelf_removed",
                    "A obra foi tirada pela moderação; fale com o suporte.").withMessageKey("shelf_removed.1");
        }
        jdbc.sql("delete from shelf.works where id = :id").param("id", work.id()).update();
        log.info("Obra tirada da Estante pelo autor: workId {}", work.id());
    }

    /** Tira um capítulo publicado (o rascunho fica). */
    @Transactional
    public void unpublishChapter(UUID ownerId, UUID bookId, UUID chapterId) {
        manuscripts.requireOwned(ownerId, bookId);
        WorkRow work = work(bookId).orElseThrow(ShelfPublishing::notPublished);
        int removed = jdbc.sql("delete from shelf.chapters where work_id = :work and source_chapter_id = :chapter")
                .param("work", work.id()).param("chapter", chapterId).update();
        if (removed == 0) {
            throw ApiException.notFound("shelf_chapter_not_published", "Este capítulo não está publicado.");
        }
        glossary.rebuild(work.id(), manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::universeId)
                .orElse(null));
    }

    /** A obra publicada do livro do autor; 404 se o livro não é dele ou não está na Estante. */
    @Transactional(readOnly = true)
    public UUID ownedWorkId(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        return work(bookId).orElseThrow(ShelfPublishing::notPublished).id();
    }

    /** O glossário da obra para o autor: todas as entradas, com as que ele escondeu. */
    @Transactional(readOnly = true)
    public List<ShelfGlossary.AuthorEntry> glossary(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        return glossary.all(work(bookId).orElseThrow(ShelfPublishing::notPublished).id());
    }

    /** Mostra ou esconde uma entrada do glossário (o autor decide o que é spoiler). */
    @Transactional
    public List<ShelfGlossary.AuthorEntry> setGlossaryHidden(UUID ownerId, UUID bookId, UUID entityId, boolean hidden) {
        manuscripts.requireOwned(ownerId, bookId);
        UUID workId = work(bookId).orElseThrow(ShelfPublishing::notPublished).id();
        glossary.setHidden(workId, entityId, hidden);
        return glossary.all(workId);
    }

    private List<Manuscripts.ChapterContent> chosen(Manuscripts.BookContent book, List<UUID> ids) {
        Set<UUID> wanted = ids == null ? null : new HashSet<>(ids);
        List<Manuscripts.ChapterContent> chosen = new ArrayList<>();
        for (Manuscripts.ChapterContent chapter : book.chapters()) {
            if (wanted == null || wanted.contains(chapter.chapterId())) {
                chosen.add(chapter);
            }
        }
        if (wanted != null && chosen.size() != wanted.size()) {
            throw ApiException.unprocessable("shelf_unknown_chapter", "Um dos capítulos não é deste livro.");
        }
        if (chosen.isEmpty()) {
            throw ApiException.unprocessable("shelf_no_chapters", "Escolha pelo menos um capítulo para publicar.");
        }
        return chosen;
    }

    /** O endereço público de cada ilustração: só imagens da biblioteca do universo do livro (fora da lixeira). */
    private java.util.function.Function<String, String> imageSource(UUID universeId) {
        return id -> {
            if (universeId == null || id == null) {
                return null;
            }
            try {
                return universes.imageUrl(universeId, UUID.fromString(id)).orElse(null);
            } catch (IllegalArgumentException e) {
                return null;
            }
        };
    }

    /**
     * Compara o capítulo com as obras de outros autores na Estante. Muito parecido ({@link ShelfPlagiarism#BLOCK})
     * recusa e desfaz a publicação; parecido ({@link ShelfPlagiarism#REVIEW}) publica e avisa a equipe. Depois, o
     * capítulo entra no índice para as próximas comparações.
     */
    private void checkPlagiarism(UUID ownerId, UUID workId, Manuscripts.ChapterContent chapter, String html) {
        List<Long> prints = ShelfPlagiarism.fingerprints(html);
        String title = ShelfRules.chapterTitle(chapter.title(), chapter.position() + 1);
        Optional<ShelfPlagiarism.Match> match = plagiarism.closest(ownerId, workId, prints);
        if (match.isPresent() && match.get().share() >= ShelfPlagiarism.BLOCK) {
            if (events != null) {
                // Tentativa recusada: a equipe decide se vira strike (a outra obra pode ser da mesma pessoa)
                events.publishEvent(new com.booksmith.common.conduct.ConductSignal(ownerId,
                        com.booksmith.common.conduct.ConductSignal.Kind.POLICY,
                        "Tentativa de publicar na Estante texto copiado da obra de outro autor",
                        "plagiarism:" + workId + ":" + chapter.chapterId()));
            }
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "shelf_plagiarism",
                    ("O capítulo \"%s\" tem trechos iguais aos da obra \"%s\", de outro autor, na Estante. Só publique "
                            + "texto seu. Se a outra obra também é sua (de outra conta), fale com o suporte.")
                            .formatted(title, match.get().title()),
                    Map.of("work", match.get().slug())).withArgs(title, match.get().title());
        }
        if (match.isPresent() && match.get().share() >= ShelfPlagiarism.REVIEW) {
            plagiarism.report(workId, title, match.get());
        }
        plagiarism.index(workId, chapter.chapterId(), prints);
    }

    private String publishChapter(UUID workId, Manuscripts.ChapterContent chapter, Instant now,
                                  java.util.function.Function<String, String> images, boolean poetry) {
        String html = readingHtml.chapter(jsonMapper.readTree(chapter.document()), images, poetry);
        int words = ShelfRules.words(html);
        if (words == 0) {
            throw ApiException.unprocessable("shelf_empty_chapter",
                    "O capítulo \"%s\" está vazio. Escreva algo antes de publicar."
                            .formatted(ShelfRules.chapterTitle(chapter.title(), chapter.position() + 1))).withArgs(ShelfRules.chapterTitle(chapter.title(), chapter.position() + 1));
        }
        String title = ShelfRules.chapterTitle(chapter.title(), chapter.position() + 1);
        jdbc.sql("""
                        insert into shelf.chapters (id, work_id, source_chapter_id, position, title, html, word_count,
                                                    edition, published_at, updated_at)
                        values (:id, :work, :source, :position, :title, :html, :words, 1, :now, :now)
                        on conflict (work_id, source_chapter_id) do update
                           set position = excluded.position, title = excluded.title, html = excluded.html,
                               word_count = excluded.word_count, edition = shelf.chapters.edition + 1,
                               updated_at = excluded.updated_at
                        """)
                .param("id", UUID.randomUUID()).param("work", workId).param("source", chapter.chapterId())
                .param("position", chapter.position()).param("title", title).param("html", html)
                .param("words", words).param("now", java.sql.Timestamp.from(now))
                .update();
        sales.markEarlyIfNew(workId, chapter.chapterId(), now);
        return html;
    }

    private static Map<String, Object> bookFields(Manuscripts.BookContent book) {
        Map<String, Object> fields = new java.util.HashMap<>();
        fields.put("title", book.title());
        fields.put("synopsis", book.synopsis());
        fields.put("cover", book.coverUrl());
        fields.put("genre", book.genre());
        fields.put("fanfic", book.fanfic());
        fields.put("fandom", book.fandom());
        fields.put("literaryGenres", (book.literaryGenres() == null ? List.<String>of() : book.literaryGenres())
                .toArray(String[]::new));
        fields.put("language", book.language() == null ? "pt-BR" : book.language());
        fields.put("ornament", book.layout() == null ? null : book.layout().ornament());
        return fields;
    }

    /** "o-ultimo-dragao-k3m9tq": o título e 6 letras aleatórias (o endereço não muda se o título mudar). */
    private String newSlug(String title) {
        String base = ShelfRules.slugBase(title);
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder suffix = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                suffix.append(SLUG_CHARS.charAt(RANDOM.nextInt(SLUG_CHARS.length())));
            }
            String slug = base + "-" + suffix;
            boolean taken = jdbc.sql("select exists (select 1 from shelf.works where slug = :slug)")
                    .param("slug", slug).query(Boolean.class).single();
            if (!taken) {
                return slug;
            }
        }
        throw new IllegalStateException("Não foi possível gerar um endereço único para a obra");
    }

    record WorkRow(UUID id, String slug, String rating, List<String> warnings, List<String> tags, String aiUse,
                   String status, String visibility, Instant publishedAt, Instant updatedAt, Instant removedAt,
                   String removedReason) {
    }

    private Optional<WorkRow> work(UUID bookId) {
        return jdbc.sql("""
                        select id, slug, rating, warnings, tags, ai_use, status, visibility, published_at, updated_at,
                               removed_at, removed_reason
                          from shelf.works where book_id = :book
                        """)
                .param("book", bookId)
                .query((rs, n) -> new WorkRow(rs.getObject("id", UUID.class), rs.getString("slug"),
                        rs.getString("rating"), strings(rs, "warnings"), strings(rs, "tags"), rs.getString("ai_use"),
                        rs.getString("status"), rs.getString("visibility"), instant(rs, "published_at"),
                        instant(rs, "updated_at"), instant(rs, "removed_at"), rs.getString("removed_reason")))
                .optional();
    }

    private Publication publication(WorkRow work) {
        List<PublishedChapter> chapters = jdbc.sql("""
                        select source_chapter_id, position, title, word_count, edition, updated_at
                          from shelf.chapters where work_id = :work order by position
                        """)
                .param("work", work.id())
                .query((rs, n) -> new PublishedChapter(rs.getObject("source_chapter_id", UUID.class),
                        rs.getInt("position"), rs.getString("title"), rs.getInt("word_count"), rs.getInt("edition"),
                        instant(rs, "updated_at")))
                .list();
        return new Publication(work.id(), work.slug(), work.rating(), work.warnings(), work.tags(), work.aiUse(),
                work.status(), work.visibility(), work.publishedAt(), work.updatedAt(), work.removedAt(),
                work.removedReason(), chapters);
    }

    static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static ApiException notPublished() {
        return ApiException.notFound("shelf_not_published", "Este livro não está na Estante.");
    }
}
