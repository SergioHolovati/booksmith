package com.booksmith.shelf.internal;

import com.booksmith.manuscript.api.Manuscripts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Estatísticas da obra para o autor (23/12/2026): quantas pessoas abriram cada capítulo, quantas chegaram até ele
 * (pela biblioteca de quem tem conta), curtidas e comentários, e as leituras dos últimos 30 dias.
 *
 * <p>Contagem: cada pessoa conta uma vez por capítulo e por dia. Quem tem conta é reconhecido pelo id; quem lê sem
 * conta, por um resumo (SHA-256) do endereço e do navegador que só existe no Redis, com prazo de 26 h. No banco fica
 * só o total do dia, sem dado pessoal. O autor lendo a própria obra e robôs de busca não contam. Redis fora do ar: não
 * conta (melhor perder umas leituras do que inflar o número).
 */
@Slf4j
@Service
public class ShelfStats {

    static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
    static final Duration ONCE_A_DAY = Duration.ofHours(26);
    static final int DAYS = 30;
    private static final String PREFIX = "shelf:read:";
    private static final Pattern BOTS = Pattern.compile(
            "bot|crawl|spider|slurp|preview|facebookexternalhit|whatsapp|telegram|curl|wget|python|java/|headless",
            Pattern.CASE_INSENSITIVE);

    private final JdbcClient jdbc;
    private final StringRedisTemplate redis;
    private final Manuscripts manuscripts;
    private final Clock clock;

    ShelfStats(JdbcClient jdbc, StringRedisTemplate redis, Manuscripts manuscripts, Clock clock) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.manuscripts = manuscripts;
        this.clock = clock;
    }

    /** Quem abriu o capítulo: o leitor com conta ({@code readerId}) ou, sem conta, o endereço e o navegador. */
    public record Visit(UUID readerId, String address, String userAgent) {
    }

    /** Conta a leitura do capítulo, se for a primeira dessa pessoa hoje. Nunca falha a leitura por causa disso. */
    public void count(UUID chapterId, UUID ownerId, Visit visit) {
        if (chapterId == null || visit == null || ownerId.equals(visit.readerId()) || robot(visit)) {
            return;
        }
        LocalDate today = LocalDate.now(clock.withZone(BRASILIA));
        String key = PREFIX + chapterId + ":" + today + ":" + who(visit);
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", ONCE_A_DAY))) {
                return;
            }
            jdbc.sql("""
                            insert into shelf.chapter_views (chapter_id, day, readers) values (:chapter, :day, 1)
                            on conflict (chapter_id, day) do update set readers = shelf.chapter_views.readers + 1
                            """)
                    .param("chapter", chapterId).param("day", today).update();
        } catch (RuntimeException e) {
            log.debug("Leitura do capítulo {} não contada: {}", chapterId, e.getMessage());
        }
    }

    static boolean robot(Visit visit) {
        String agent = visit.userAgent();
        return visit.readerId() == null && (agent == null || agent.isBlank() || BOTS.matcher(agent).find());
    }

    /** A pessoa, sem dado pessoal: o id de quem tem conta, ou o resumo do endereço e do navegador. */
    static String who(Visit visit) {
        if (visit.readerId() != null) {
            return "u" + visit.readerId();
        }
        String raw = (visit.address() == null ? "" : visit.address()) + "|"
                + (visit.userAgent() == null ? "" : visit.userAgent());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "a" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Um capítulo publicado. {@code readers}: aberturas (uma por pessoa e dia) desde a publicação; {@code readers7d}:
     * nos últimos 7 dias; {@code reached}: leitores com conta cujo ponto de leitura está neste capítulo ou depois;
     * {@code stopped}: leitores com conta parados neste capítulo há mais de 14 dias (sem contar o último capítulo, onde
     * quem está em dia espera o próximo).
     */
    public record ChapterStat(int number, UUID sourceChapterId, String title, long readers, long readers7d,
                              int reached, int stopped, int likes, int comments) {
    }

    public record Day(LocalDate day, long readers) {
    }

    /**
     * {@code readers}: soma das aberturas de todos os capítulos; {@code library}: pessoas com a obra na biblioteca;
     * {@code followers}: quem segue o autor; {@code days}: os últimos 30 dias, de hoje para trás, só os que têm leitura.
     */
    public record Stats(long readers, long readers7d, int library, int followers, List<ChapterStat> chapters,
                        List<Day> days) {
    }

    /** As estatísticas da obra do livro; vazio se o livro não está na Estante. */
    @Transactional(readOnly = true)
    public Optional<Stats> of(UUID ownerId, UUID bookId) {
        manuscripts.requireOwned(ownerId, bookId);
        Optional<UUID> work = jdbc.sql("select id from shelf.works where book_id = :book and owner_id = :owner")
                .param("book", bookId).param("owner", ownerId).query(UUID.class).optional();
        if (work.isEmpty()) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock.withZone(BRASILIA));
        List<ChapterStat> chapters = jdbc.sql("""
                        with c as (select id, source_chapter_id, title, position,
                                          row_number() over (order by position) as number,
                                          max(position) over () as last_position
                                     from shelf.chapters where work_id = :work),
                             l as (select lc.position, l.read_at
                                     from shelf.library l join shelf.chapters lc on lc.id = l.last_chapter_id
                                    where l.work_id = :work and l.user_id <> :owner)
                        select c.number, c.source_chapter_id, c.title,
                               coalesce((select sum(v.readers) from shelf.chapter_views v where v.chapter_id = c.id), 0) as readers,
                               coalesce((select sum(v.readers) from shelf.chapter_views v
                                          where v.chapter_id = c.id and v.day > :week), 0) as readers7d,
                               (select count(*) from l where l.position >= c.position) as reached,
                               (select count(*) from l where l.position = c.position and c.position < c.last_position
                                   and l.read_at < now() - interval '14 days') as stopped,
                               (select count(*) from shelf.likes k where k.chapter_id = c.id and k.user_id <> :owner) as likes,
                               (select count(*) from shelf.comments m where m.chapter_id = c.id and m.user_id <> :owner
                                   and m.deleted_at is null and m.hidden_at is null) as comments
                          from c order by c.position
                        """)
                .param("work", work.get()).param("owner", ownerId).param("week", today.minusDays(7))
                .query((rs, n) -> new ChapterStat(rs.getInt("number"), rs.getObject("source_chapter_id", UUID.class),
                        rs.getString("title"), rs.getLong("readers"), rs.getLong("readers7d"), rs.getInt("reached"),
                        rs.getInt("stopped"), rs.getInt("likes"), rs.getInt("comments")))
                .list();
        List<Day> days = jdbc.sql("""
                        select v.day, sum(v.readers) as readers
                          from shelf.chapter_views v join shelf.chapters c on c.id = v.chapter_id
                         where c.work_id = :work and v.day > :since
                         group by v.day order by v.day desc
                        """)
                .param("work", work.get()).param("since", today.minusDays(DAYS))
                .query((rs, n) -> new Day(rs.getObject("day", LocalDate.class), rs.getLong("readers")))
                .list();
        int library = jdbc.sql("select count(*) from shelf.library where work_id = :work and user_id <> :owner")
                .param("work", work.get()).param("owner", ownerId).query(Integer.class).single();
        int followers = jdbc.sql("select count(*) from shelf.follows where author_id = :owner")
                .param("owner", ownerId).query(Integer.class).single();
        long readers = chapters.stream().mapToLong(ChapterStat::readers).sum();
        long readers7d = chapters.stream().mapToLong(ChapterStat::readers7d).sum();
        return Optional.of(new Stats(readers, readers7d, library, followers, chapters, days));
    }
}
