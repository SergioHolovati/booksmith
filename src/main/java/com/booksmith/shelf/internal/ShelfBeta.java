package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.manuscript.api.Manuscripts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.booksmith.shelf.internal.ShelfPublishing.instant;

/**
 * Leitura beta (23/12/2026): o autor publica a obra como "private" e manda um link de convite; quem abre o link com
 * conta entra na lista e passa a ler e comentar (por parágrafo, como na Estante, e os comentários chegam ao editor).
 * O autor vê quem entrou, tira quem quiser e pode trocar o link (o anterior para de funcionar). Até {@link #MAX}
 * leitores por obra. A classificação indicativa continua valendo para cada convidado.
 */
@Slf4j
@Service
public class ShelfBeta {

    static final int MAX = 50;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{20,40}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Manuscripts manuscripts;
    private final UserDirectory users;
    private final Clock clock;

    ShelfBeta(JdbcClient jdbc, Manuscripts manuscripts, UserDirectory users, Clock clock) {
        this.jdbc = jdbc;
        this.manuscripts = manuscripts;
        this.users = users;
        this.clock = clock;
    }

    public record Reader(UUID id, String name, Instant joinedAt) {
    }

    /** Para o autor: o token do link ativo (null = desligado), os convidados e o limite. */
    public record State(String token, List<Reader> readers, int max) {
    }

    /** O que o convidado vê antes de aceitar. {@code mine}: o próprio autor abriu o link. */
    public record Invite(String title, String authorName, String coverUrl, long chapters, boolean accepted,
                         boolean mine, String slug) {
    }

    private record Work(UUID id, String slug) {
    }

    private record Owned(String slug, UUID owner) {
    }

    @Transactional(readOnly = true)
    public State state(UUID ownerId, UUID bookId) {
        return state(work(ownerId, bookId).id());
    }

    /** Gera um link novo (o anterior para de funcionar). */
    @Transactional
    public State newLink(UUID ownerId, UUID bookId) {
        Work work = work(ownerId, bookId);
        jdbc.sql("""
                        insert into shelf.beta_links (work_id, token, created_at) values (:work, :token, :now)
                        on conflict (work_id) do update set token = excluded.token, created_at = excluded.created_at
                        """)
                .param("work", work.id()).param("token", newToken())
                .param("now", java.sql.Timestamp.from(Instant.now(clock))).update();
        return state(work.id());
    }

    /** Desliga o link: quem já entrou continua lendo. */
    @Transactional
    public State disableLink(UUID ownerId, UUID bookId) {
        Work work = work(ownerId, bookId);
        jdbc.sql("delete from shelf.beta_links where work_id = :work").param("work", work.id()).update();
        return state(work.id());
    }

    @Transactional
    public State removeReader(UUID ownerId, UUID bookId, UUID readerId) {
        Work work = work(ownerId, bookId);
        jdbc.sql("delete from shelf.beta_readers where work_id = :work and user_id = :user")
                .param("work", work.id()).param("user", readerId).update();
        return state(work.id());
    }

    /** O convite pelo token; 404 se o link não existe mais (trocado, desligado ou a obra saiu do ar). */
    @Transactional(readOnly = true)
    public Invite invite(String token, UUID userId) {
        UUID workId = workByToken(token);
        return jdbc.sql("""
                        select w.title, w.cover_url, w.owner_id, w.slug,
                               (select count(*) from shelf.chapters c where c.work_id = w.id) as chapters,
                               exists (select 1 from shelf.beta_readers r where r.work_id = w.id and r.user_id = :user) as accepted
                          from shelf.works w where w.id = :work
                        """)
                .param("work", workId).param("user", userId == null ? new UUID(0, 0) : userId)
                .query((rs, n) -> {
                    UUID owner = rs.getObject("owner_id", UUID.class);
                    boolean mine = owner.equals(userId);
                    boolean accepted = rs.getBoolean("accepted");
                    return new Invite(rs.getString("title"), users.publicName(owner).orElse(null),
                            rs.getString("cover_url"), rs.getLong("chapters"), accepted, mine,
                            accepted || mine ? rs.getString("slug") : null);
                })
                .single();
    }

    /** Aceita o convite e devolve o endereço da obra. 409 {@code shelf_beta_full} se a lista está cheia. */
    @Transactional
    public String accept(String token, UUID userId) {
        UUID workId = workByToken(token);
        // Trava a obra para dois aceites ao mesmo tempo não passarem do limite
        Owned work = jdbc.sql("select slug, owner_id from shelf.works where id = :id for update").param("id", workId)
                .query((rs, n) -> new Owned(rs.getString("slug"), rs.getObject("owner_id", UUID.class)))
                .single();
        if (work.owner().equals(userId)) {
            return work.slug(); // o próprio autor abriu o link
        }
        int count = jdbc.sql("select count(*) from shelf.beta_readers where work_id = :work")
                .param("work", workId).query(Integer.class).single();
        boolean already = jdbc.sql("select exists (select 1 from shelf.beta_readers where work_id = :work and user_id = :user)")
                .param("work", workId).param("user", userId).query(Boolean.class).single();
        if (!already && count >= MAX) {
            throw new ApiException(HttpStatus.CONFLICT, "shelf_beta_full",
                    "A leitura beta desta obra já tem " + MAX + " leitores. Peça ao autor para abrir uma vaga.");
        }
        jdbc.sql("insert into shelf.beta_readers (work_id, user_id, joined_at) values (:work, :user, :now) on conflict do nothing")
                .param("work", workId).param("user", userId)
                .param("now", java.sql.Timestamp.from(Instant.now(clock))).update();
        if (!already) {
            log.info("Leitor beta entrou: workId {} ({} leitores)", workId, count + 1);
        }
        return work.slug();
    }

    private UUID workByToken(String token) {
        Optional<UUID> work = !validToken(token) ? Optional.empty()
                : jdbc.sql("""
                                select w.id from shelf.beta_links l join shelf.works w on w.id = l.work_id
                                 where l.token = :token and w.visibility = 'private' and w.removed_at is null
                                """)
                        .param("token", token).query(UUID.class).optional();
        return work.orElseThrow(() -> ApiException.notFound("shelf_beta_invite_not_found",
                "Este convite não vale mais. Peça um link novo ao autor."));
    }

    private Work work(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        return jdbc.sql("select id, slug from shelf.works where book_id = :book and owner_id = :owner")
                .param("book", bookId).param("owner", ownerId)
                .query((rs, n) -> new Work(rs.getObject("id", UUID.class), rs.getString("slug")))
                .optional()
                .orElseThrow(() -> ApiException.notFound("shelf_work_not_found",
                        "Publique o livro como leitura beta antes de convidar leitores."));
    }

    private State state(UUID workId) {
        String token = jdbc.sql("select token from shelf.beta_links where work_id = :work").param("work", workId)
                .query(String.class).optional().orElse(null);
        List<Reader> readers = jdbc.sql("select user_id, joined_at from shelf.beta_readers where work_id = :work order by joined_at")
                .param("work", workId)
                .query((rs, n) -> {
                    UUID id = rs.getObject("user_id", UUID.class);
                    // Só o nome de autor: o nome de exibição pode ser o real ou o começo do e-mail (e há menores no app)
                    return new Reader(id, users.publicName(id).orElse(null),
                            instant(rs, "joined_at"));
                })
                .list();
        return new State(token, readers, MAX);
    }

    static String newToken() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static boolean validToken(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }
}
