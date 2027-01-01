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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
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

    public static final int MAX_PRAISE = 3;
    public static final int MAX_PRAISE_TEXT = 300;
    public static final int MAX_PRAISE_NAME = 60;
    public static final int MAX_SAMPLE = 30_000;
    public static final int MAX_LEADS = 20_000;
    public static final int MAX_DONE = 60;

    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{1,58}[a-z0-9]");
    private static final Pattern TASK = Pattern.compile("[a-z0-9-]{1,40}");
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final TypeReference<List<Praise>> PRAISES = new TypeReference<>() {
    };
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
    /** O plano da conta: o Autor+ inclui o marketing (opcional nos testes). */
    private com.booksmith.billing.api.Entitlements entitlements;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEntitlements(com.booksmith.billing.api.Entitlements entitlements) {
        this.entitlements = entitlements;
    }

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

    /** O que um leitor disse do livro (o autor escreve; {@code name} pode ficar vazio). */
    public record Praise(String text, String name) {
    }

    /**
     * A página do livro, como o autor vê (com os números). {@code sample}: o primeiro capítulo aparece na página;
     * {@code leadsOpen}: o "me avise do lançamento"; {@code leads}: quantos pediram.
     */
    public record Page(String slug, boolean published, List<Link> links, long views, Map<String, Long> clicks,
                       boolean sample, List<Praise> praise, boolean leadsOpen, long leads) {
    }

    /** O que o autor manda ao salvar a página. */
    public record PageChange(String slug, List<Link> links, boolean publish, boolean sample, List<Praise> praise,
                             boolean leadsOpen) {
    }

    /** Um post do calendário, com a marca de postado e a frase da imagem. */
    public record Post(UUID id, int day, String kind, String idea, String caption, List<String> hashtags, String time,
                       boolean posted, String cardText) {
    }

    /** O plano de lançamento: a data, os textos da IA (null até montar) e as tarefas feitas. */
    public record Launch(LocalDate launchDate, BookMarketing.LaunchTexts texts, List<String> done) {
    }

    /** Quem pediu aviso do lançamento. */
    public record Lead(UUID id, String email, Instant createdAt) {
    }

    /**
     * Tudo do marketing de um livro. {@code kit} e {@code page} são null até existirem; {@code leadsEnabled}: o "me
     * avise" está ligado neste servidor; {@code coverUrl} e {@code title}: para a imagem dos posts.
     */
    public record State(Kit kit, Page page, List<Post> posts, String suggestedSlug, Launch launch,
                        boolean leadsEnabled, String coverUrl, String title) {
    }

    /**
     * O que a página pública mostra (sem números nem nada do autor além do que ele pôs no kit). {@code launchDate} só
     * enquanto o lançamento não chegou; {@code sampleTitle} null sem o primeiro capítulo.
     */
    public record PublicPage(String slug, String title, String coverUrl, String logline, String slogan,
                             String longSynopsis, List<String> hooks, List<String> comparables, List<String> palette,
                             List<Link> links, List<Praise> praise, LocalDate launchDate, boolean sample,
                             String sampleTitle, boolean leadsOpen) {
    }

    /** O primeiro capítulo, para ler na página. */
    public record Sample(String bookTitle, String chapterTitle, List<String> paragraphs) {
    }

    /** As listas ({@link MarketingProperties#allowed}) ou um plano com o marketing (Autor+). */
    public boolean available(UUID userId) {
        return properties.allowed(userId) || entitlements != null && entitlements.limits(userId).marketing();
    }

    public void requireAvailable(UUID userId) {
        if (!available(userId)) {
            throw ApiException.notFound("marketing_not_available", "O marketing do livro ainda não está aberto para a sua conta.");
        }
    }

    void requireBook(UUID ownerId, UUID bookId) {
        requireAvailable(ownerId);
        manuscripts.requireOwned(ownerId, bookId);
    }

    public State state(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        String title = manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::title).orElse("");
        return new State(kit(bookId).orElse(null), page(bookId).orElse(null), posts(bookId), slugOf(title),
                launch(bookId), properties.leadsEnabled(), manuscripts.bookContent(ownerId, bookId).coverUrl(), title);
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
        // O trecho do capítulo já passou na conferência ao publicar e não muda aqui: confere só o texto da página
        Optional<Page> current = page(bookId);
        if (current.map(Page::published).orElse(false)
                && blocked(ownerId, bookId, clean, current.get().praise(), null) != null) {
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
    public Page savePage(UUID ownerId, UUID bookId, PageChange change) {
        requireBook(ownerId, bookId);
        String slug = change.slug();
        boolean publish = change.publish();
        String address = slug == null ? "" : slug.strip().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(address).matches()) {
            throw ApiException.unprocessable("marketing_slug_invalid",
                    "O endereço tem de 3 a 60 letras minúsculas, números ou hífen, sem hífen no começo nem no fim.");
        }
        List<Link> clean = links(change.links());
        List<Praise> praise = praise(change.praise());
        String cover = null;
        Sample sample = null;
        if (publish) {
            Kit kit = kit(bookId).orElseThrow(() -> ApiException.unprocessable("marketing_kit_missing",
                    "Monte e salve o kit da marca antes de publicar a página."));
            sample = change.sample() ? firstChapter(ownerId, bookId) : null;
            ApiException refusal = blocked(ownerId, bookId, kit, praise, sample);
            if (refusal != null) {
                throw refusal;
            }
            cover = manuscripts.bookContent(ownerId, bookId).coverUrl();
        }
        try {
            jdbc.sql("""
                            insert into marketing.pages (book_id, owner_id, slug, published, cover_url, links, sample_on,
                                sample_title, sample_text, praise, leads_open)
                            values (:book, :owner, :slug, :published, :cover, cast(:links as jsonb), :sampleOn,
                                :sampleTitle, :sampleText, cast(:praise as jsonb), :leadsOpen)
                            on conflict (book_id) do update set slug = excluded.slug, published = excluded.published,
                                cover_url = coalesce(excluded.cover_url, marketing.pages.cover_url),
                                links = excluded.links, sample_on = excluded.sample_on,
                                sample_title = case when not excluded.sample_on then null
                                    when :publish then excluded.sample_title else marketing.pages.sample_title end,
                                sample_text = case when not excluded.sample_on then null
                                    when :publish then excluded.sample_text else marketing.pages.sample_text end,
                                praise = excluded.praise, leads_open = excluded.leads_open, updated_at = now()
                            """)
                    .param("book", bookId).param("owner", ownerId).param("slug", address).param("published", publish)
                    .param("publish", publish)
                    .param("cover", cover).param("links", json.writeValueAsString(clean))
                    .param("sampleOn", change.sample())
                    .param("sampleTitle", sample == null ? null : sample.chapterTitle())
                    .param("sampleText", sample == null ? null : String.join("\n\n", sample.paragraphs()))
                    .param("praise", json.writeValueAsString(praise)).param("leadsOpen", change.leadsOpen())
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

    /** No máximo {@link #MAX_PRAISE}, sem as vazias, nos tamanhos. */
    static List<Praise> praise(List<Praise> items) {
        List<Praise> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (Praise item : items) {
            String text = item == null ? "" : clip(item.text(), MAX_PRAISE_TEXT);
            if (!text.isEmpty() && out.size() < MAX_PRAISE) {
                String name = clip(item.name(), MAX_PRAISE_NAME);
                out.add(new Praise(text, name.isEmpty() ? null : name));
            }
        }
        return out;
    }

    /**
     * O primeiro capítulo com texto (até {@link #MAX_SAMPLE} caracteres, cortado num parágrafo inteiro), ou null se o
     * livro ainda não tem texto.
     */
    Sample firstChapter(UUID ownerId, UUID bookId) {
        Manuscripts.BookText book = manuscripts.bookText(ownerId, bookId);
        return book.chapters().stream()
                .sorted(java.util.Comparator.comparingInt(Manuscripts.ChapterText::position))
                .map(c -> new Sample(book.title(), c.title() == null ? "" : clip(c.title(), 200),
                        sampleParagraphs(c.blocks().stream().map(Manuscripts.Block::text).toList())))
                .filter(sample -> !sample.paragraphs().isEmpty())
                .findFirst().orElse(null);
    }

    /** Os parágrafos do trecho, sem os vazios, até {@link #MAX_SAMPLE} caracteres somados. */
    static List<String> sampleParagraphs(List<String> blocks) {
        List<String> out = new ArrayList<>();
        int total = 0;
        for (String block : blocks) {
            for (String paragraph : (block == null ? "" : block).split("\\n+")) {
                String text = paragraph.strip();
                if (text.isEmpty()) {
                    continue;
                }
                if (total + text.length() > MAX_SAMPLE) {
                    return out;
                }
                out.add(text);
                total += text.length() + 2;
            }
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
    ApiException blocked(UUID ownerId, UUID bookId, Kit kit, List<Praise> praise, Sample sample) {
        if ("18".equals(manuscripts.ageRating(ownerId, bookId))) {
            return ApiException.unprocessable("marketing_page_blocked", "Livro com classificação 18 não tem página aberta.")
                    .withMessageKey("marketing_page_blocked.1");
        }
        String title = manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::title).orElse("");
        StringBuilder text = new StringBuilder(kit.publicText());
        for (Praise item : praise) {
            text.append('\n').append(item.text()).append(item.name() == null ? "" : " — " + item.name());
        }
        List<ContentRatings.ChapterText> parts = new ArrayList<>();
        parts.add(new ContentRatings.ChapterText("page", title, text.toString()));
        if (sample != null) {
            parts.add(new ContentRatings.ChapterText("sample", sample.chapterTitle(), String.join("\n\n", sample.paragraphs())));
        }
        Optional<List<ContentRatings.ChapterVerdict>> verdicts = ratings.rate(title, parts);
        if (verdicts.isEmpty()) {
            return ApiException.unprocessable("marketing_page_blocked",
                    "A conferência do texto está desligada neste servidor; a página não pode ir ao ar.")
                    .withMessageKey("marketing_page_blocked.2");
        }
        for (ContentRatings.ChapterVerdict verdict : verdicts.get()) {
            if ("BLOCKED".equals(verdict.rating()) || "18".equals(verdict.rating())) {
                return ApiException.unprocessable("marketing_page_blocked",
                        "O texto da página (kit, falas dos leitores ou primeiro capítulo) não pode ficar aberto: " + verdict.reason())
                        .withMessageKey("marketing_page_blocked.3").withArgs(verdict.reason());
            }
        }
        return null;
    }

    Optional<Page> page(UUID bookId) {
        return jdbc.sql("""
                        select slug, published, links::text as links, views, clicks::text as clicks, sample_on,
                            praise::text as praise, leads_open,
                            (select count(*) from marketing.leads l where l.book_id = p.book_id) as leads
                        from marketing.pages p where book_id = :book
                        """)
                .param("book", bookId)
                .query((rs, n) -> new Page(rs.getString("slug"), rs.getBoolean("published"),
                        json.readValue(rs.getString("links"), LINKS), rs.getLong("views"),
                        json.readValue(rs.getString("clicks"), CLICKS), rs.getBoolean("sample_on"),
                        json.readValue(rs.getString("praise"), PRAISES), rs.getBoolean("leads_open"),
                        rs.getLong("leads")))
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
        record Row(UUID bookId, UUID ownerId, String cover, String links, String praise, String sampleTitle,
                   boolean sample, boolean leadsOpen) {
        }
        String address = slug == null ? "" : slug.toLowerCase(Locale.ROOT);
        String columns = "book_id, owner_id, cover_url, links::text, praise::text, sample_title, sample_text is not null, leads_open";
        String sql = count
                ? "update marketing.pages set views = views + 1 where slug = :slug and published returning " + columns
                : "select " + columns + " from marketing.pages where slug = :slug and published";
        Row row = jdbc.sql(sql)
                .param("slug", address)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getBoolean(8)))
                .optional()
                .orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        Kit kit = kit(row.bookId()).orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        String title = manuscripts.bookBrief(row.ownerId(), row.bookId()).map(Manuscripts.BookBrief::title).orElse("");
        LocalDate launch = launchDate(row.bookId());
        return new PublicPage(address, title, row.cover(), kit.logline(), kit.slogan(),
                kit.longSynopsis().isEmpty() ? kit.shortSynopsis() : kit.longSynopsis(), kit.hooks(),
                kit.comparables(), kit.palette(), json.readValue(row.links(), LINKS), json.readValue(row.praise(), PRAISES),
                launch != null && launch.isAfter(today()) ? launch : null, row.sample(),
                row.sample() ? row.sampleTitle() : null, properties.leadsEnabled() && row.leadsOpen());
    }

    /** O primeiro capítulo da página publicada, para ler ali. Sem trecho ou sem página: 404. */
    public Sample publicSample(String slug) {
        record Row(UUID bookId, UUID ownerId, String title, String text) {
        }
        Row row = jdbc.sql("""
                        select book_id, owner_id, sample_title, sample_text from marketing.pages
                        where slug = :slug and published and sample_text is not null
                        """)
                .param("slug", slug == null ? "" : slug.toLowerCase(Locale.ROOT))
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4)))
                .optional()
                .orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        String title = manuscripts.bookBrief(row.ownerId(), row.bookId()).map(Manuscripts.BookBrief::title).orElse("");
        return new Sample(title, row.title(), sampleParagraphs(List.of(row.text())));
    }

    // ---- "Me avise do lançamento" ----

    /**
     * Confere a forma do e-mail sem expressão regular (sem risco de travar com texto montado para isso): até 254
     * letras, um só "@", até 64 antes dele, sem espaço, e um domínio com ponto e sem partes vazias.
     */
    static boolean looksLikeEmail(String mail) {
        if (mail == null || mail.isEmpty() || mail.length() > 254) {
            return false;
        }
        int at = mail.indexOf('@');
        if (at < 1 || at > 64 || at != mail.lastIndexOf('@')) {
            return false;
        }
        for (int i = 0; i < mail.length(); i++) {
            if (Character.isWhitespace(mail.charAt(i))) {
                return false;
            }
        }
        String[] parts = mail.substring(at + 1).split("\\.", -1);
        if (parts.length < 2) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Guarda o e-mail de quem pediu aviso na página publicada. Responde igual com e-mail repetido, com a lista cheia
     * ou com o campo-isca preenchido (robô): quem está de fora não descobre nada da lista.
     *
     * @param trap o campo escondido da página; gente não preenche
     * @throws ApiException 422 {@code marketing_lead_invalid} (e-mail estranho ou sem o aceite); 404 sem a página ou
     *                      com o aviso desligado
     */
    @Transactional
    public void addLead(String slug, String email, boolean consent, String trap) {
        String address = slug == null ? "" : slug.toLowerCase(Locale.ROOT);
        UUID bookId = jdbc.sql("select book_id from marketing.pages where slug = :slug and published and leads_open")
                .param("slug", address).query(UUID.class).optional()
                .filter(b -> properties.leadsEnabled())
                .orElseThrow(() -> ApiException.notFound("marketing_page_not_found", "Página não encontrada."));
        if (trap != null && !trap.isBlank()) {
            return;
        }
        String mail = email == null ? "" : email.strip();
        if (!looksLikeEmail(mail)) {
            throw ApiException.unprocessable("marketing_lead_invalid", "Confira o e-mail.")
                    .withMessageKey("marketing_lead_invalid.1");
        }
        if (!consent) {
            throw ApiException.unprocessable("marketing_lead_invalid", "Marque que aceita receber o aviso do autor.")
                    .withMessageKey("marketing_lead_invalid.2");
        }
        jdbc.sql("""
                        insert into marketing.leads (id, book_id, email)
                        select :id, :book, :email
                        where (select count(*) from marketing.leads where book_id = :book) < :max
                        on conflict do nothing
                        """)
                .param("id", UUID.randomUUID()).param("book", bookId).param("email", mail).param("max", MAX_LEADS)
                .update();
    }

    public List<Lead> leads(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        return jdbc.sql("select id, email, created_at from marketing.leads where book_id = :book order by created_at desc")
                .param("book", bookId)
                .query((rs, n) -> new Lead(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getTimestamp(3).toInstant()))
                .list();
    }

    public void removeLead(UUID ownerId, UUID bookId, UUID leadId) {
        requireBook(ownerId, bookId);
        jdbc.sql("delete from marketing.leads where id = :id and book_id = :book")
                .param("id", leadId).param("book", bookId).update();
    }

    // ---- Plano de lançamento ----

    Launch launch(UUID bookId) {
        return jdbc.sql("select launch_date, texts::text, done::text from marketing.launches where book_id = :book")
                .param("book", bookId)
                .query((rs, n) -> new Launch(rs.getObject(1, LocalDate.class),
                        rs.getString(2) == null ? null : json.readValue(rs.getString(2), BookMarketing.LaunchTexts.class),
                        json.readValue(rs.getString(3), STRINGS)))
                .optional().orElse(new Launch(null, null, List.of()));
    }

    private LocalDate launchDate(UUID bookId) {
        return launch(bookId).launchDate();
    }

    static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    /**
     * Grava a data do lançamento e as tarefas feitas.
     *
     * @param date yyyy-MM-dd ou vazio
     * @throws ApiException 422 {@code marketing_launch_invalid} com data estranha
     */
    public Launch saveLaunch(UUID ownerId, UUID bookId, String date, List<String> done) {
        requireBook(ownerId, bookId);
        LocalDate when = parseDate(date);
        List<String> tasks = new ArrayList<>();
        if (done != null) {
            for (String task : done) {
                if (task != null && TASK.matcher(task).matches() && !tasks.contains(task) && tasks.size() < MAX_DONE) {
                    tasks.add(task);
                }
            }
        }
        jdbc.sql("""
                        insert into marketing.launches (book_id, owner_id, launch_date, done)
                        values (:book, :owner, :date, cast(:done as jsonb))
                        on conflict (book_id) do update set launch_date = excluded.launch_date, done = excluded.done,
                            updated_at = now()
                        """)
                .param("book", bookId).param("owner", ownerId).param("date", when)
                .param("done", json.writeValueAsString(tasks))
                .update();
        return launch(bookId);
    }

    static LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        try {
            LocalDate when = LocalDate.parse(date.strip());
            if (when.getYear() < 2000 || when.getYear() > 2100) {
                throw new DateTimeParseException("fora do intervalo", date, 0);
            }
            return when;
        } catch (DateTimeParseException e) {
            throw ApiException.unprocessable("marketing_launch_invalid", "Confira a data do lançamento.")
                    .withMessageKey("marketing_launch_invalid.1").causedBy(e);
        }
    }

    /** A IA monta os textos do lançamento a partir do kit (um uso); ficam salvos para o autor editar. */
    public BookMarketing.LaunchTexts generateLaunch(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        Kit kit = kit(bookId).orElseThrow(() -> ApiException.unprocessable("marketing_kit_missing",
                "Monte e salve o kit da marca antes do lançamento."));
        return saveLaunchTexts(ownerId, bookId, ai.launch(ownerId, bookId, kit));
    }

    /** Salva os textos editados. Sem a descrição da loja: 422 {@code marketing_launch_invalid}. */
    public BookMarketing.LaunchTexts saveLaunchTexts(UUID ownerId, UUID bookId, BookMarketing.LaunchTexts texts) {
        requireBook(ownerId, bookId);
        BookMarketing.LaunchTexts clean = texts == null ? null : texts.cleaned();
        if (clean == null) {
            throw ApiException.unprocessable("marketing_launch_invalid", "Escreva pelo menos a descrição da loja.")
                    .withMessageKey("marketing_launch_invalid.2");
        }
        jdbc.sql("""
                        insert into marketing.launches (book_id, owner_id, texts) values (:book, :owner, cast(:texts as jsonb))
                        on conflict (book_id) do update set texts = excluded.texts, updated_at = now()
                        """)
                .param("book", bookId).param("owner", ownerId).param("texts", json.writeValueAsString(clean))
                .update();
        return clean;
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
        // O calendário anterior saiu: o upsert só insere
        posts.forEach(post -> upsertPost(ownerId, bookId, post));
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

    /** Troca a frase da imagem do post (vazia: volta a usar a ideia do post). */
    public Post saveCardText(UUID ownerId, UUID bookId, UUID postId, String text) {
        requireBook(ownerId, bookId);
        String card = clip(text, BookMarketing.Post.MAX_CARD);
        int changed = jdbc.sql("update marketing.posts set card_text = :card where id = :id and book_id = :book")
                .param("card", card.isEmpty() ? null : card).param("id", postId).param("book", bookId).update();
        if (changed == 0) {
            throw ApiException.notFound("marketing_post_not_found", "Post não encontrado.");
        }
        return posts(bookId).stream().filter(p -> p.id().equals(postId)).findFirst().orElseThrow();
    }

    /**
     * Junta posts ao calendário (do agente, depois que o autor aceita): o dia que já tem post troca o texto, menos o
     * que já foi postado. Os posts já vêm limpos ({@link BookMarketing.Post#cleaned}).
     *
     * @return quantos entraram ou mudaram
     */
    @Transactional
    int mergePosts(UUID ownerId, UUID bookId, List<BookMarketing.Post> posts) {
        requireBook(ownerId, bookId);
        int changed = 0;
        for (BookMarketing.Post post : posts) {
            changed += upsertPost(ownerId, bookId, post);
        }
        return changed;
    }

    /** Grava o post do dia; o dia que já tem post troca o texto, menos o que já foi postado. */
    private int upsertPost(UUID ownerId, UUID bookId, BookMarketing.Post post) {
        return jdbc.sql("""
                        insert into marketing.posts (id, book_id, owner_id, day, kind, idea, caption, hashtags, post_time,
                            card_text)
                        values (:id, :book, :owner, :day, :kind, :idea, :caption, cast(:tags as jsonb), :time, :card)
                        on conflict (book_id, day) do update set kind = excluded.kind, idea = excluded.idea,
                            caption = excluded.caption, hashtags = excluded.hashtags, post_time = excluded.post_time,
                            card_text = excluded.card_text
                        where marketing.posts.posted_at is null
                        """)
                .param("id", UUID.randomUUID()).param("book", bookId).param("owner", ownerId)
                .param("day", post.day()).param("kind", post.kind()).param("idea", post.idea())
                .param("caption", post.caption()).param("tags", json.writeValueAsString(post.hashtags()))
                .param("time", post.time()).param("card", post.cardText())
                .update();
    }

    public void clearCalendar(UUID ownerId, UUID bookId) {
        requireBook(ownerId, bookId);
        jdbc.sql("delete from marketing.posts where book_id = :book").param("book", bookId).update();
    }

    List<Post> posts(UUID bookId) {
        return jdbc.sql("""
                        select id, day, kind, idea, caption, hashtags::text as tags, post_time,
                            posted_at is not null as posted, card_text
                        from marketing.posts where book_id = :book order by day
                        """)
                .param("book", bookId)
                .query((rs, n) -> new Post(rs.getObject("id", UUID.class), rs.getInt("day"), rs.getString("kind"),
                        rs.getString("idea"), rs.getString("caption"), json.readValue(rs.getString("tags"), STRINGS),
                        rs.getString("post_time"), rs.getBoolean("posted"), rs.getString("card_text")))
                .list();
    }

    static String clip(String text, int max) {
        String clean = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return clean.length() <= max ? clean : clean.substring(0, max).strip();
    }
}
