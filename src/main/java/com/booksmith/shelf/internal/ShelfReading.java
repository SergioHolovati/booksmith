package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.booksmith.shelf.internal.ShelfPublishing.instant;
import static com.booksmith.shelf.internal.ShelfPublishing.strings;

/**
 * A leitura: vitrine, ficha da obra, capítulo e página do autor. Sem conta, só o que é público; com conta, também o
 * que é da pessoa (curtiu, segue, está na biblioteca, onde parou). Obra tirada pela moderação some para todos, menos
 * para o autor no painel de publicação. Classificação indicativa: cada pessoa só vê e abre obras da faixa da idade
 * dela ({@link ShelfRules#maxRatingFor}); sem conta, até 12 anos. O autor sempre abre as próprias obras.
 */
@Service
public class ShelfReading {

    static final int PAGE_SIZE = 24;

    private static final String CARD_COLUMNS = """
            w.id, w.slug, w.title, w.synopsis, w.cover_url, w.genre, w.fanfic, w.fandom, w.literary_genres, w.rating,
            w.warnings, w.tags,
            w.ai_use, w.status, w.owner_id, w.updated_at, w.visibility,
            (select count(*) from shelf.chapters c where c.work_id = w.id) as chapters,
            (select coalesce(sum(c.word_count), 0) from shelf.chapters c where c.work_id = w.id) as words,
            (select count(*) from shelf.likes l join shelf.chapters c on c.id = l.chapter_id where c.work_id = w.id) as likes
            """;

    private final JdbcClient jdbc;
    private final UserDirectory users;
    /** Os selos de desafio do autor (null nos testes de unidade). */
    private com.booksmith.manuscript.api.Manuscripts manuscripts;

    ShelfReading(JdbcClient jdbc, UserDirectory users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setManuscripts(com.booksmith.manuscript.api.Manuscripts manuscripts) {
        this.manuscripts = manuscripts;
    }

    /** A obra na vitrine e nas listas. {@code beta}: leitura beta, só para os convidados do autor. */
    public record WorkCard(UUID id, String slug, String title, String synopsis, String coverUrl, String genre,
                           boolean fanfic, String fandom, String rating, List<String> warnings, List<String> tags,
                           String aiUse, String status, UUID authorId, String authorName, long chapters, long words,
                           long likes, Instant updatedAt, List<String> literaryGenres, boolean beta) {

        public WorkCard(UUID id, String slug, String title, String synopsis, String coverUrl, String genre,
                        boolean fanfic, String fandom, String rating, List<String> warnings, List<String> tags,
                        String aiUse, String status, UUID authorId, String authorName, long chapters, long words,
                        long likes, Instant updatedAt, List<String> literaryGenres) {
            this(id, slug, title, synopsis, coverUrl, genre, fanfic, fandom, rating, warnings, tags, aiUse, status,
                    authorId, authorName, chapters, words, likes, updatedAt, literaryGenres, false);
        }

        public WorkCard(UUID id, String slug, String title, String synopsis, String coverUrl, String genre,
                        boolean fanfic, String fandom, String rating, List<String> warnings, List<String> tags,
                        String aiUse, String status, UUID authorId, String authorName, long chapters, long words,
                        long likes, Instant updatedAt) {
            this(id, slug, title, synopsis, coverUrl, genre, fanfic, fandom, rating, warnings, tags, aiUse, status,
                    authorId, authorName, chapters, words, likes, updatedAt, List.of());
        }
    }

    /**
     * Filtros da vitrine; todos opcionais. {@code maxRating}: até essa classificação (ex.: "12").
     * {@code excludeTags}: esconde obras com qualquer uma dessas tags. {@code sort}: "recent" (padrão), "popular", "read",
     * "liked" ou "new" (ver {@link #orderBy}).
     */
    public record Filter(String query, String genre, Boolean fanfic, String tag, String maxRating, String status,
                         int page, List<String> excludeTags, String sort, String fandom, String literaryGenre) {

        public Filter(String query, String genre, Boolean fanfic, String tag, String maxRating, String status,
                      int page, List<String> excludeTags, String sort) {
            this(query, genre, fanfic, tag, maxRating, status, page, excludeTags, sort, null, null);
        }

        public Filter(String query, String genre, Boolean fanfic, String tag, String maxRating, String status, int page) {
            this(query, genre, fanfic, tag, maxRating, status, page, List.of(), "recent");
        }
    }

    public record ChapterRef(int number, String title, int words, Instant updatedAt) {
    }

    /**
     * A ficha da obra; {@code reader} vem preenchido só para quem está logado. {@code ornament}: o ornamento de canto
     * da diagramação do livro ({@code none}, {@code classic}…); nulo na obra publicada antes dele.
     */
    public record WorkDetail(WorkCard work, List<ChapterRef> chapters, ReaderState reader, String ornament,
                             Instant nextChapterAt) {

        public WorkDetail(WorkCard work, List<ChapterRef> chapters, ReaderState reader, String ornament) {
            this(work, chapters, reader, ornament, null);
        }
    }

    /** O que é da pessoa logada nesta obra. {@code lastChapter}: o número do capítulo onde parou (0 = não leu). */
    public record ReaderState(boolean mine, boolean followingAuthor, boolean inLibrary, int lastChapter,
                              double progress) {
    }

    /** Um capítulo para ler. {@code beta}: a obra está em leitura beta (o app não oferece compartilhar trechos). */
    public record ChapterView(String workSlug, String workTitle, UUID authorId, String authorName, String rating,
                              List<String> warnings, int number, int total, String title, String html, int words,
                              Instant updatedAt, long likes, boolean liked, long comments, String ornament,
                              boolean beta) {

        public ChapterView(String workSlug, String workTitle, UUID authorId, String authorName, String rating,
                           List<String> warnings, int number, int total, String title, String html, int words,
                           Instant updatedAt, long likes, boolean liked, long comments, String ornament) {
            this(workSlug, workTitle, authorId, authorName, rating, warnings, number, total, title, html, words, updatedAt,
                    likes, liked, comments, ornament, false);
        }

        public ChapterView(String workSlug, String workTitle, UUID authorId, String authorName, String rating,
                           List<String> warnings, int number, int total, String title, String html, int words,
                           Instant updatedAt, long likes, boolean liked, long comments) {
            this(workSlug, workTitle, authorId, authorName, rating, warnings, number, total, title, html, words, updatedAt,
                    likes, liked, comments, null);
        }
    }

    /** {@code challenges}: os meses em que o autor completou o desafio de escrita ("2027-01"), do mais novo. */
    public record AuthorPage(UUID id, String name, long followers, boolean following, List<WorkCard> works,
                             List<String> challenges) {

        public AuthorPage(UUID id, String name, long followers, boolean following, List<WorkCard> works) {
            this(id, name, followers, following, works, List.of());
        }
    }

    @Transactional(readOnly = true)
    public List<WorkCard> browse(Filter filter) {
        return browse(filter, null);
    }

    /** Um fandom da vitrine e quantas obras dele o leitor pode ver. */
    public record Fandom(String name, long works) {
    }

    /**
     * Os fandoms com obras na vitrine (até a faixa do leitor), os mais escritos primeiro: sugestões no formulário do
     * livro e a lista para explorar. O mesmo fandom com letras diferentes conta junto (vale o nome mais usado).
     */
    @Transactional(readOnly = true)
    public List<Fandom> fandoms(UUID readerId) {
        return jdbc.sql("""
                        select mode() within group (order by btrim(w.fandom)) as name, count(*) as works
                          from shelf.works w
                         where w.visibility = 'public' and w.removed_at is null and w.fanfic
                           and w.fandom is not null and btrim(w.fandom) <> '' and w.rating = any(:ratings)
                         group by lower(btrim(w.fandom))
                         order by works desc, name
                         limit 40
                        """)
                .param("ratings", ShelfRules.ratingsUpTo(maxRating(readerId)).toArray(String[]::new))
                .query((rs, n) -> new Fandom(rs.getString("name"), rs.getLong("works")))
                .list();
    }

    /** A vitrine que {@code readerId} (null = sem conta) pode ver: nunca acima da faixa da idade. */
    @Transactional(readOnly = true)
    public List<WorkCard> browse(Filter filter, UUID readerId) {
        StringBuilder where = new StringBuilder("w.visibility = 'public' and w.removed_at is null");
        Map<String, Object> params = new HashMap<>();
        if (filter.query() != null && !filter.query().isBlank()) {
            where.append(" and (w.title ilike :q or w.synopsis ilike :q or w.fandom ilike :q)");
            params.put("q", "%" + filter.query().strip().replace("%", "").replace("_", "") + "%");
        }
        if (filter.genre() != null && !filter.genre().isBlank()) {
            where.append(" and w.genre = :genre");
            params.put("genre", filter.genre());
        }
        if (filter.fanfic() != null) {
            where.append(" and w.fanfic = :fanfic");
            params.put("fanfic", filter.fanfic());
        }
        if (filter.fandom() != null && !filter.fandom().isBlank()) {
            where.append(" and lower(btrim(w.fandom)) = lower(:fandom)");
            params.put("fandom", filter.fandom().strip());
        }
        if (filter.literaryGenre() != null && !filter.literaryGenre().isBlank()) {
            where.append(" and w.literary_genres @> array[:literaryGenre]::text[]");
            params.put("literaryGenre", filter.literaryGenre().strip().toLowerCase(java.util.Locale.ROOT));
        }
        if (filter.tag() != null && !filter.tag().isBlank()) {
            where.append(" and w.tags @> array[:tag]::text[]");
            params.put("tag", filter.tag().strip().toLowerCase(java.util.Locale.ROOT));
        }
        String max = maxRating(readerId);
        if (filter.maxRating() != null && ShelfRules.RATINGS.contains(filter.maxRating())
                && ShelfRules.allowed(filter.maxRating(), max)) {
            max = filter.maxRating();
        }
        where.append(" and w.rating = any(:ratings)");
        params.put("ratings", ShelfRules.ratingsUpTo(max).toArray(String[]::new));
        if (filter.status() != null && ShelfRules.STATUSES.contains(filter.status())) {
            where.append(" and w.status = :status");
            params.put("status", filter.status());
        }
        List<String> hidden = filter.excludeTags() == null ? List.of() : filter.excludeTags().stream()
                .filter(t -> t != null && !t.isBlank()).map(t -> t.strip().toLowerCase(java.util.Locale.ROOT))
                .limit(20).toList();
        if (!hidden.isEmpty()) {
            where.append(" and not (w.tags && :hidden::text[])");
            params.put("hidden", hidden.toArray(String[]::new));
        }
        params.put("limit", PAGE_SIZE);
        // Teto na página: um número enorme estouraria o int e viraria OFFSET negativo (erro 500)
        params.put("offset", Math.clamp(filter.page(), 0, 10_000) * PAGE_SIZE);
        // Só obras com pelo menos um capítulo publicado
        where.append(" and exists (select 1 from shelf.chapters c where c.work_id = w.id)");
        String order = orderBy(filter.sort());
        if (RANKINGS.contains(filter.sort())) {
            // Ranking: só entra quem tem o que contar no período (obra sem leitor nenhum não é "mais lida")
            where.append(" and ").append(order.substring(0, order.lastIndexOf(" desc"))).append(" > 0");
        }
        return cards("select " + CARD_COLUMNS + " from shelf.works w where " + where
                + " order by " + order + ", w.updated_at desc limit :limit offset :offset", params);
    }

    /** Os rankings da vitrine: mais lidos e mais curtidos nos últimos 30 dias. */
    static final java.util.Set<String> RANKINGS = java.util.Set.of("read", "liked");

    /**
     * A ordem da vitrine. {@code popular}: curtidas dos últimos 7 dias ("Em alta"); {@code read}: leitores distintos
     * nos últimos 30 dias; {@code liked}: curtidas dos últimos 30 dias; {@code new}: estreias (primeira publicação);
     * o resto: atualizadas por último. O autor não conta nos próprios números.
     */
    static String orderBy(String sort) {
        return switch (sort == null ? "" : sort) {
            case "popular" -> likesSince("7 days") + " desc";
            case "liked" -> likesSince("30 days") + " desc";
            case "read" -> """
                    (select count(*) from shelf.library b where b.work_id = w.id and b.user_id <> w.owner_id
                      and b.read_at > now() - interval '30 days') desc""";
            case "new" -> "w.published_at desc";
            default -> "w.updated_at desc";
        };
    }

    private static String likesSince(String interval) {
        return """
                (select count(*) from shelf.likes l join shelf.chapters c on c.id = l.chapter_id
                  where c.work_id = w.id and l.user_id <> w.owner_id and l.created_at > now() - interval '%s')"""
                .formatted(interval);
    }

    @Transactional(readOnly = true)
    public WorkDetail work(String slug, UUID readerId) {
        WorkCard card = readableCard(slug, readerId);
        List<ChapterRef> chapters = jdbc.sql("""
                        select title, word_count, updated_at from shelf.chapters where work_id = :work order by position
                        """)
                .param("work", card.id())
                .query(new org.springframework.jdbc.core.RowMapper<ChapterRef>() {
                    @Override
                    public ChapterRef mapRow(ResultSet rs, int n) throws SQLException {
                        return new ChapterRef(n + 1, rs.getString("title"), rs.getInt("word_count"),
                                instant(rs, "updated_at"));
                    }
                })
                .list();
        // O próximo capítulo agendado: só a data (título e texto ficam com o autor até a hora)
        Instant next = jdbc.sql("""
                        select min(release_at) from shelf.scheduled_chapters where work_id = :work and failed_at is null
                        """)
                .param("work", card.id()).query(java.sql.Timestamp.class).list().stream()
                .filter(java.util.Objects::nonNull).map(java.sql.Timestamp::toInstant).findFirst().orElse(null);
        return new WorkDetail(card, chapters, readerId == null ? null : readerState(card, readerId), ornament(card.id()),
                next);
    }

    @Transactional(readOnly = true)
    public ChapterView chapter(String slug, int number, UUID readerId) {
        WorkCard card = readableCard(slug, readerId);
        List<UUID> ids = chapterIds(card.id());
        if (number < 1 || number > ids.size()) {
            throw ApiException.notFound("shelf_chapter_not_found", "Capítulo não encontrado.");
        }
        UUID chapterId = ids.get(number - 1);
        return jdbc.sql("""
                        select c.title, c.html, c.word_count, c.updated_at,
                               (select w.ornament from shelf.works w where w.id = c.work_id) as ornament,
                               (select count(*) from shelf.likes l where l.chapter_id = c.id) as likes,
                               exists (select 1 from shelf.likes l where l.chapter_id = c.id and l.user_id = :reader) as liked,
                               (select count(*) from shelf.comments m
                                 where m.chapter_id = c.id and m.deleted_at is null and m.hidden_at is null) as comments
                          from shelf.chapters c where c.id = :id
                        """)
                .param("id", chapterId).param("reader", readerId == null ? new UUID(0, 0) : readerId)
                .query((rs, n) -> new ChapterView(card.slug(), card.title(), card.authorId(), card.authorName(),
                        card.rating(), card.warnings(), number, ids.size(), rs.getString("title"), rs.getString("html"),
                        rs.getInt("word_count"), instant(rs, "updated_at"), rs.getLong("likes"), rs.getBoolean("liked"),
                        rs.getLong("comments"), rs.getString("ornament"), card.beta()))
                .single();
    }

    /** O ornamento de canto da obra (nulo na publicada antes dele). */
    private String ornament(UUID workId) {
        return jdbc.sql("select ornament from shelf.works where id = :id").param("id", workId)
                .query(String.class).optional().orElse(null);
    }

    /**
     * O id do capítulo publicado (número 1, 2…) de uma obra que {@code readerId} pode ler; 404 se não existe, 403
     * {@code shelf_age_restricted} se a obra está acima da faixa da idade.
     */
    @Transactional(readOnly = true)
    public UUID chapterId(String slug, int number, UUID readerId) {
        WorkCard card = readableCard(slug, readerId);
        List<UUID> ids = chapterIds(card.id());
        if (number < 1 || number > ids.size()) {
            throw ApiException.notFound("shelf_chapter_not_found", "Capítulo não encontrado.");
        }
        return ids.get(number - 1);
    }

    /** A obra visível pelo endereço (pública ou não listada, fora do ar não). */
    @Transactional(readOnly = true)
    public WorkCard visibleCard(String slug) {
        Map<String, Object> params = Map.of("slug", slug == null ? "" : slug);
        List<WorkCard> found = cards("select " + CARD_COLUMNS
                + " from shelf.works w where w.slug = :slug and w.removed_at is null", params);
        if (found.isEmpty() || found.getFirst().chapters() == 0) {
            throw ApiException.notFound("shelf_work_not_found", "Obra não encontrada na Estante.");
        }
        return found.getFirst();
    }

    /**
     * A obra visível que {@code readerId} pode ler: leitura beta só para os convidados (403 {@code shelf_private}) e,
     * depois, pela idade; o autor sempre lê a própria.
     */
    @Transactional(readOnly = true)
    public WorkCard readableCard(String slug, UUID readerId) {
        WorkCard card = visibleCard(slug);
        if (card.beta() && !card.authorId().equals(readerId) && !betaReader(card.id(), readerId)) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "shelf_private",
                    readerId == null
                            ? "Esta obra está em leitura beta, só para convidados. Entre na conta com que você aceitou o convite."
                            : "Esta obra está em leitura beta, só para convidados do autor. Peça o link de convite a ele.",
                    Map.of("signedIn", readerId != null));
        }
        String max = maxRating(readerId);
        if (!card.authorId().equals(readerId) && !ShelfRules.allowed(card.rating(), max)) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "shelf_age_restricted",
                    readerId == null
                            ? "Esta obra é para maiores de %s anos. Entre na sua conta para ler.".formatted(card.rating())
                            : !users.hasDocument(readerId)
                            ? "Sem CPF na conta, a Estante mostra só obras Livre. Informe o CPF no Perfil para ler esta."
                            : "18".equals(card.rating()) && users.age(readerId).orElse(0) >= 18
                            ? "Esta obra é para maiores de 18 anos. Para ler, sua idade precisa estar confirmada pelo CPF."
                            : "Esta obra é indicada para maiores de %s anos.".formatted(card.rating()),
                    Map.of("rating", card.rating(), "signedIn", readerId != null,
                            "needsDocument", readerId != null && !users.hasDocument(readerId)));
        }
        return card;
    }

    /** Se a pessoa aceitou o convite da leitura beta da obra. */
    boolean betaReader(UUID workId, UUID readerId) {
        return readerId != null && jdbc.sql("select exists (select 1 from shelf.beta_readers where work_id = :work and user_id = :user)")
                .param("work", workId).param("user", readerId).query(Boolean.class).single();
    }

    /** Até que classificação a pessoa lê: sem conta, até 12; conta sem CPF, só Livre; com CPF, a faixa da idade. */
    String maxRating(UUID readerId) {
        if (readerId == null) {
            return ShelfRules.ANONYMOUS_MAX;
        }
        return users.hasDocument(readerId)
                ? ShelfRules.maxRatingFor(users.age(readerId).orElse(null), users.ageVerified(readerId))
                : ShelfRules.NO_DOCUMENT_MAX;
    }

    @Transactional(readOnly = true)
    public AuthorPage author(UUID authorId, UUID readerId) {
        List<String> ratings = authorId.equals(readerId) ? ShelfRules.RATINGS
                : ShelfRules.ratingsUpTo(maxRating(readerId));
        List<WorkCard> works = cards("select " + CARD_COLUMNS + " from shelf.works w where w.owner_id = :author"
                + " and w.visibility = 'public' and w.removed_at is null and w.rating = any(:ratings)"
                + " and exists (select 1 from shelf.chapters c where c.work_id = w.id) order by w.updated_at desc",
                Map.of("author", authorId, "ratings", ratings.toArray(String[]::new)));
        String name = users.publicName(authorId)
                .orElseThrow(() -> ApiException.notFound("shelf_author_not_found", "Autor não encontrado."));
        long followers = jdbc.sql("select count(*) from shelf.follows where author_id = :author")
                .param("author", authorId).query(Long.class).single();
        boolean following = readerId != null && jdbc.sql(
                        "select exists (select 1 from shelf.follows where author_id = :author and follower_id = :reader)")
                .param("author", authorId).param("reader", readerId).query(Boolean.class).single();
        List<String> challenges = manuscripts == null ? List.of() : manuscripts.completedChallenges(authorId);
        return new AuthorPage(authorId, name, followers, following, works, challenges);
    }

    /** Biblioteca: as obras guardadas, da lida mais recentemente para a mais antiga. */
    @Transactional(readOnly = true)
    public List<WorkCard> library(UUID userId) {
        return cards("select " + CARD_COLUMNS + " from shelf.library b join shelf.works w on w.id = b.work_id"
                + " where b.user_id = :user and w.removed_at is null"
                + " and (w.rating = any(:ratings) or w.owner_id = :user)"
                + " order by coalesce(b.read_at, b.added_at) desc",
                Map.of("user", userId, "ratings", ShelfRules.ratingsUpTo(maxRating(userId)).toArray(String[]::new)));
    }

    /** Novidades de quem a pessoa segue: obras atualizadas, da mais recente para a mais antiga. */
    @Transactional(readOnly = true)
    public List<WorkCard> following(UUID userId) {
        return cards("select " + CARD_COLUMNS + " from shelf.follows f join shelf.works w on w.owner_id = f.author_id"
                + " where f.follower_id = :user and w.visibility = 'public' and w.removed_at is null"
                + " and w.rating = any(:ratings)"
                + " and exists (select 1 from shelf.chapters c where c.work_id = w.id)"
                + " order by w.updated_at desc limit 50",
                Map.of("user", userId, "ratings", ShelfRules.ratingsUpTo(maxRating(userId)).toArray(String[]::new)));
    }

    List<UUID> chapterIds(UUID workId) {
        return jdbc.sql("select id from shelf.chapters where work_id = :work order by position")
                .param("work", workId).query(UUID.class).list();
    }

    private ReaderState readerState(WorkCard card, UUID readerId) {
        boolean following = jdbc.sql(
                        "select exists (select 1 from shelf.follows where author_id = :author and follower_id = :reader)")
                .param("author", card.authorId()).param("reader", readerId).query(Boolean.class).single();
        var library = jdbc.sql("select last_chapter_id, progress from shelf.library where user_id = :reader and work_id = :work")
                .param("reader", readerId).param("work", card.id())
                .query((rs, n) -> new Object[]{rs.getObject("last_chapter_id", UUID.class), rs.getDouble("progress")})
                .optional();
        int last = 0;
        double progress = 0;
        if (library.isPresent() && library.get()[0] != null) {
            last = chapterIds(card.id()).indexOf((UUID) library.get()[0]) + 1;
            progress = (double) library.get()[1];
        }
        return new ReaderState(card.authorId().equals(readerId), following, library.isPresent(), last, progress);
    }

    private List<WorkCard> cards(String sql, Map<String, Object> params) {
        Map<UUID, String> names = new HashMap<>();
        return jdbc.sql(sql).params(params)
                .query((rs, n) -> {
                    UUID owner = rs.getObject("owner_id", UUID.class);
                    String author = names.computeIfAbsent(owner, id -> users.publicName(id).orElse("Autor"));
                    return new WorkCard(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("title"),
                            rs.getString("synopsis"), rs.getString("cover_url"), rs.getString("genre"),
                            rs.getBoolean("fanfic"), rs.getString("fandom"), rs.getString("rating"),
                            strings(rs, "warnings"), strings(rs, "tags"), rs.getString("ai_use"), rs.getString("status"),
                            owner, author, rs.getLong("chapters"), rs.getLong("words"), rs.getLong("likes"),
                            instant(rs, "updated_at"), strings(rs, "literary_genres"),
                            "private".equals(rs.getString("visibility")));
                })
                .list();
    }
}
