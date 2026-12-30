package com.booksmith.marketing.internal;

import com.booksmith.assist.api.BookMarketing;
import com.booksmith.assist.api.BookMarketing.Kit;
import com.booksmith.assist.api.ContentRatings;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * O marketing de um livro: o kit da marca, a página pública e o calendário de posts. Tudo é do autor do livro; a
 * página publicada abre para qualquer um, depois de a IA conferir o texto (nada de 18 nem de conteúdo bloqueado em
 * página aberta, e sem a conferência não publica).
 */
@Slf4j
@Service
public class MarketingService {

    public static final int MAX_LINKS = 8;
    public static final int MAX_URL = 500;
    public static final int MAX_LABEL = 40;
    /** As lojas que a página conhece (o app mostra o nome e o ícone); "site" e "other" levam o nome do autor. */
    public static final Set<String> STORES = Set.of("amazon", "clube", "uiclap", "google", "kobo", "apple", "estante",
            "site", "other");

    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{1,58}[a-z0-9]");
    private static final TypeReference<List<Link>> LINKS = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Long>> CLICKS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Manuscripts manuscripts;
    private final BookMarketing ai;
    private final ContentRatings ratings;
    private final MarketingProperties properties;

    MarketingService(JdbcClient jdbc, JsonMapper json, Manuscripts manuscripts, BookMarketing ai,
                     ContentRatings ratings, MarketingProperties properties) {
        this.jdbc = jdbc;
        this.json = json;
        this.manuscripts = manuscripts;
        this.ai = ai;
        this.ratings = ratings;
        this.properties = properties;
    }

    /** Um link de loja: {@code store} da lista {@link #STORES}; {@code label} só em "site" e "other". */
    public record Link(String store, String label, String url) {
    }

    /** A página do livro, como o autor vê (com os números). */
    public record Page(String slug, boolean published, List<Link> links, long views, Map<String, Long> clicks) {
    }

    /** Um post do calendário, com a marca de postado. */
    public record Post(UUID id, int day, String kind, String idea, String caption, List<String> hashtags, String time,
                       boolean posted) {
    }

    /** Tudo do marketing de um livro. {@code kit} e {@code page} são null até existirem. */
    public record State(Kit kit, Page page, List<Post> posts, String suggestedSlug) {
    }

    /** O que a página pública mostra (sem números nem nada do autor além do que ele pôs no kit). */
    public record PublicPage(String slug, String title, String coverUrl, String logline, String slogan,
                             String longSynopsis, List<String> hooks, List<String> comparables, List<String> palette,
                             List<Link> links) {
    }

    public boolean available(UUID userId) {
        return properties.allowed(userId);
    }

    public void requireAvailable(UUID userId) {
        if (!available(userId)) {
            throw ApiException.notFound("marketing_not_available", "O marketing do livro ainda não está aberto para a sua conta.");
        }
    }

    private void requireBook(UUID ownerId, UUID bookId) {
        requireAvailable(ownerId);
        manuscripts.requireOwned(ownerId, bookId);
    }

    public State state(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        String title = manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::title).orElse("");
        return new State(kit(bookId).orElse(null), page(bookId).orElse(null), posts(bookId), slugOf(title));
    }

    // ---- Kit da marca ----

    /** A IA monta o kit (um uso) e ele já fica salvo: o autor edita depois. */
    public Kit generateKit(UUID ownerId, UUID bookId, String wishes) {
        requireBook(ownerId, bookId);
        Kit kit = ai.kit(ownerId, bookId, wishes);
        return saveKit(ownerId, bookId, kit);
    }

    /**
     * Salva o kit editado. Com a página no ar, o texto novo passa pela conferência; se não passar, a página sai do ar
     * (o kit fica salvo e o autor vê o motivo ao publicar de novo).
     */
    @Transactional
    public Kit saveKit(UUID ownerId, UUID bookId, Kit kit) {
        requireBook(ownerId, bookId);
        Kit clean = kit == null ? null : kit.cleaned();
        if (clean == null) {
            throw ApiException.unprocessable("marketing_kit_invalid", "Escreva pelo menos a logline ou a sinopse curta.");
        }
        jdbc.sql("""
                        insert into marketing.kits (book_id, owner_id, kit) values (:book, :owner, cast(:kit as jsonb))
                        on conflict (book_id) do update set kit = excluded.kit, updated_at = now()
                        """)
                .param("book", bookId).param("owner", ownerId).param("kit", json.writeValueAsString(clean))
                .update();
        if (page(bookId).map(Page::published).orElse(false) && blocked(ownerId, bookId, clean) != null) {
            jdbc.sql("update marketing.pages set published = false, updated_at = now() where book_id = :book")
                    .param("book", bookId).update();
            log.info("Página de marketing do livro {} saiu do ar: o kit novo não passou na conferência", bookId);
        }
        return clean;
    }

    Optional<Kit> kit(UUID bookId) {
        return jdbc.sql("select kit::text from marketing.kits where book_id = :book").param("book", bookId)
                .query(String.class).optional().map(text -> json.readValue(text, Kit.class));
    }

    // ---- Página pública ----

    /**
     * Grava o endereço e os links e, com {@code publish}, põe a página no ar (antes, a conferência do texto).
     *
     * @throws ApiException 409 {@code marketing_slug_taken}; 422 {@code marketing_slug_invalid},
     *                      {@code marketing_link_invalid}, {@code marketing_kit_missing}, {@code marketing_page_blocked}
     */
    @Transactional
    public Page savePage(UUID ownerId, UUID bookId, String slug, List<Link> links, boolean publish) {
        requireBook(ownerId, bookId);
        String address = slug == null ? "" : slug.strip().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(address).matches()) {
            throw ApiException.unprocessable("marketing_slug_invalid",
                    "O endereço tem de 3 a 60 letras minúsculas, números ou hífen, sem hífen no começo nem no fim.");
        }
        List<Link> clean = links(links);
        String cover = null;
        if (publish) {
            Kit kit = kit(bookId).orElseThrow(() -> ApiException.unprocessable("marketing_kit_missing",
                    "Monte e salve o kit da marca antes de publicar a página."));
            ApiException refusal = blocked(ownerId, bookId, kit);
            if (refusal != null) {
                throw refusal;
            }
            cover = manuscripts.bookContent(ownerId, bookId).coverUrl();
        }
        try {
            jdbc.sql("""
                            insert into marketing.pages (book_id, owner_id, slug, published, cover_url, links)
                            values (:book, :owner, :slug, :published, :cover, cast(:links as jsonb))
                            on conflict (book_id) do update set slug = excluded.slug, published = excluded.published,
                                cover_url = coalesce(excluded.cover_url, marketing.pages.cover_url),
                                links = excluded.links, updated_at = now()
                            """)
                    .param("book", bookId).param("owner", ownerId).param("slug", address).param("published", publish)
                    .param("cover", cover).param("links", json.writeValueAsString(clean))
                    .update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "marketing_slug_taken",
                    "Esse endereço já é de outro livro. Escolha outro.").causedBy(e);
        }
        return page(bookId).orElseThrow();
    }

    /** Só https, endereço com host, loja conhecida; no máximo {@link #MAX_LINKS}. */
    static List<Link> links(List<Link> links) {
        List<Link> out = new ArrayList<>();
        if (links == null) {
            return out;
        }
        if (links.size() > MAX_LINKS) {
            throw ApiException.unprocessable("marketing_link_invalid", "No máximo " + MAX_LINKS + " links.")
                    .withMessageKey("marketing_link_invalid.1").withArgs(MAX_LINKS);
        }
        for (Link link : links) {
            String store = link == null || link.store() == null ? "" : link.store().strip().toLowerCase(Locale.ROOT);
            String url = link == null || link.url() == null ? "" : link.url().strip();
            if (!STORES.contains(store) || !https(url)) {
                throw ApiException.unprocessable("marketing_link_invalid",
                        "Cada link precisa de uma loja da lista e de um endereço que comece com https://.")
                        .withMessageKey("marketing_link_invalid.2");
            }
            String label = "site".equals(store) || "other".equals(store) ? clip(link.label(), MAX_LABEL) : null;
            out.add(new Link(store, label == null || label.isEmpty() ? null : label, url));
        }
        return out;
    }

    static boolean https(String url) {
        if (url.length() > MAX_URL || url.chars().anyMatch(c -> c <= ' ')) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getHost().contains(".")
                    && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * O erro que explica por que a página não pode ir ao ar, ou null se pode: livro 18 (pela classificação do autor ou da IA) ou texto
     * bloqueado. Sem a conferência (IA desligada), não vai.
     */
    ApiException blocked(UUID ownerId, UUID bookId, Kit kit) {
        if ("18".equals(manuscripts.ageRating(ownerId, bookId))) {
            return ApiException.unprocessable("marketing_page_blocked", "Livro com classificação 18 não tem página aberta.")
                    .withMessageKey("marketing_page_blocked.1");
        }
        String title = manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::title).orElse("");
        Optional<List<ContentRatings.ChapterVerdict>> verdicts = ratings.rate(title,
                List.of(new ContentRatings.ChapterText("page", title, kit.publicText())));
        if (verdicts.isEmpty()) {
            return ApiException.unprocessable("marketing_page_blocked",
                    "A conferência do texto está desligada neste servidor; a página não pode ir ao ar.")
                    .withMessageKey("marketing_page_blocked.2");
        }
        for (ContentRatings.ChapterVerdict verdict : verdicts.get()) {
            if ("BLOCKED".equals(verdict.rating()) || "18".equals(verdict.rating())) {
                return ApiException.unprocessable("marketing_page_blocked",
                        "O texto do kit não pode ir para uma página aberta: " + verdict.reason())
                        .withMessageKey("marketing_page_blocked.3").withArgs(verdict.reason());
            }
        }
        return null;
    }

    Optional<Page> page(UUID bookId) {
        return jdbc.sql("""
                        select slug, published, links::text as links, views, clicks::text as clicks
                        from marketing.pages where book_id = :book
                        """)
                .param("book", bookId)
                .query((rs, n) -> new Page(rs.getString("slug"), rs.getBoolean("published"),
                        json.readValue(rs.getString("links"), LINKS), rs.getLong("views"),
                        json.readValue(rs.getString("clicks"), CLICKS)))
                .optional();
    }

    /** A página publicada, para qualquer um; conta uma visita. Não publicada ou inexistente: 404. */
    @Transactional
    public PublicPage publicPage(String slug) {
        return load(slug, true);
    }

    /** A mesma página para a prévia dos links (robôs do WhatsApp, Instagram…): não conta visita. */
    public PublicPage preview(String slug) {
        return load(slug, false);
    }

    private PublicPage load(String slug, boolean count) {
        record Row(UUID bookId, UUID ownerId, String cover, String links) {
        }
        String address = slug == null ? "" : slug.toLowerCase(Locale.ROOT);
        String sql = count
                ? """
                  update marketing.pages set views = views + 1
                  where slug = :slug and published returning book_id, owner_id, cover_url, links::text
                  """
                : "select book_id, owner_id, cover_url, links::text from marketing.pages where slug = :slug and published";
        Row row = jdbc.sql(sql)
                .param("slug", address)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4)))
                .optional()
                .orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        Kit kit = kit(row.bookId()).orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        String title = manuscripts.bookBrief(row.ownerId(), row.bookId()).map(Manuscripts.BookBrief::title).orElse("");
        return new PublicPage(address, title, row.cover(), kit.logline(), kit.slogan(),
                kit.longSynopsis().isEmpty() ? kit.shortSynopsis() : kit.longSynopsis(), kit.hooks(),
                kit.comparables(), kit.palette(), json.readValue(row.links(), LINKS));
    }

    /** Um clique num link da página publicada (só lojas que a página tem). */
    public void click(String slug, String store) {
        String key = store == null ? "" : store.toLowerCase(Locale.ROOT);
        if (!STORES.contains(key)) {
            return;
        }
        jdbc.sql("""
                        update marketing.pages
                        set clicks = jsonb_set(clicks, array[cast(:store as text)], to_jsonb(coalesce((clicks->>:store)::bigint, 0) + 1))
                        where slug = :slug and published
                          and exists (select 1 from jsonb_array_elements(links) l where l->>'store' = :store)
                        """)
                .param("store", key).param("slug", slug == null ? "" : slug.toLowerCase(Locale.ROOT))
                .update();
    }

    /** Endereço sugerido a partir do título: sem acento, minúsculas, hífen no lugar de espaço. */
    static String slugOf(String title) {
        String plain = Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (plain.length() > 60) {
            plain = plain.substring(0, 60).replaceAll("-+$", "");
        }
        return plain.length() < 3 ? "meu-livro" : plain;
    }

    // ---- Calendário de posts ----

    /** A IA monta o calendário a partir do kit salvo (um uso); o calendário anterior é trocado. */
    @Transactional
    public List<Post> generateCalendar(UUID ownerId, UUID bookId, int days) {
        requireBook(ownerId, bookId);
        Kit kit = kit(bookId).orElseThrow(() -> ApiException.unprocessable("marketing_kit_missing",
                "Monte e salve o kit da marca antes do calendário."));
        List<BookMarketing.Post> posts = ai.calendar(ownerId, bookId, kit, days);
        jdbc.sql("delete from marketing.posts where book_id = :book").param("book", bookId).update();
        for (BookMarketing.Post post : posts) {
            jdbc.sql("""
                            insert into marketing.posts (id, book_id, owner_id, day, kind, idea, caption, hashtags, post_time)
                            values (:id, :book, :owner, :day, :kind, :idea, :caption, cast(:tags as jsonb), :time)
                            """)
                    .param("id", UUID.randomUUID()).param("book", bookId).param("owner", ownerId)
                    .param("day", post.day()).param("kind", post.kind()).param("idea", post.idea())
                    .param("caption", post.caption()).param("tags", json.writeValueAsString(post.hashtags()))
                    .param("time", post.time())
                    .update();
        }
        return posts(bookId);
    }

    public Post markPosted(UUID ownerId, UUID bookId, UUID postId, boolean posted) {
        requireBook(ownerId, bookId);
        int changed = jdbc.sql("""
                        update marketing.posts set posted_at = case when :posted then coalesce(posted_at, now()) end
                        where id = :id and book_id = :book
                        """)
                .param("posted", posted).param("id", postId).param("book", bookId).update();
        if (changed == 0) {
            throw ApiException.notFound("marketing_post_not_found", "Post não encontrado.");
        }
        return posts(bookId).stream().filter(p -> p.id().equals(postId)).findFirst().orElseThrow();
    }

    public void clearCalendar(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        jdbc.sql("delete from marketing.posts where book_id = :book").param("book", bookId).update();
    }

    List<Post> posts(UUID bookId) {
        return jdbc.sql("""
                        select id, day, kind, idea, caption, hashtags::text as tags, post_time, posted_at is not null as posted
                        from marketing.posts where book_id = :book order by day
                        """)
                .param("book", bookId)
                .query((rs, n) -> new Post(rs.getObject("id", UUID.class), rs.getInt("day"), rs.getString("kind"),
                        rs.getString("idea"), rs.getString("caption"), json.readValue(rs.getString("tags"), STRINGS),
                        rs.getString("post_time"), rs.getBoolean("posted")))
                .list();
    }

    static String clip(String text, int max) {
        String clean = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return clean.length() <= max ? clean : clean.substring(0, max).strip();
    }
}
