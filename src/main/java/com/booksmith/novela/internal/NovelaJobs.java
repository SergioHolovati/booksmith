package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.ImageReviews;
import com.booksmith.universe.api.Universes;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.MessageSource;
import org.springframework.context.event.EventListener;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * A fila das imagens da novela (05/12/2026): rostos, folha de personagem, folha de cenário ou objeto e quadro da cena.
 * O pedido confere tudo na hora (o erro de validação volta como antes) e a geração, que leva de 20 segundos a um
 * minuto, roda aqui em segundo plano. A tela consulta {@link #status} até a imagem sair e avisa quando ela foi para a
 * revisão da equipe ou foi recusada pela moderação.
 */
@Slf4j
@Service
public class NovelaJobs {

    public static final String SHEET = "sheet";
    public static final String FACES = "faces";
    public static final String WORLD = "world";
    public static final String FRAME = "frame";

    /** Gerações ao mesmo tempo: o ilustrador tem a sua própria fila (2 por vez), estas só esperam a vez dela. */
    static final int WORKERS = 2;
    /** Uma geração que passa disto foi perdida (o servidor reiniciou no meio): vira falha para o autor refazer. */
    static final Duration STALE = Duration.ofMinutes(15);
    /** As terminadas há menos que isto voltam na consulta, para a tela avisar e recarregar. */
    static final Duration RECENT = Duration.ofMinutes(10);

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final Universes universes;
    private final ImageReviews reviews;
    private final MessageSource messages;
    private final Clock clock;
    private final ExecutorService pool = Executors.newFixedThreadPool(WORKERS, Thread.ofVirtual().factory());

    NovelaJobs(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, Universes universes, ImageReviews reviews,
               MessageSource messages, Clock clock) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.universes = universes;
        this.reviews = reviews;
        this.messages = messages;
        this.clock = clock;
    }

    /**
     * Uma geração: {@code running}, {@code done} ou {@code failed} (com {@code error} no idioma de quem pediu).
     *
     * @param inReview a imagem entrou, mas a moderação mandou para a revisão da equipe (pode ser removida)
     */
    public record Job(UUID id, String kind, UUID targetId, String status, String error, UUID imageId,
                      boolean inReview, Instant createdAt, Instant finishedAt) {
    }

    /**
     * @param jobs     as que estão rodando e as terminadas há pouco
     * @param inReview as imagens atuais da novela (folhas, rostos e quadros) que esperam a revisão da equipe
     */
    public record Status(List<Job> jobs, List<UUID> inReview) {
    }

    /**
     * Põe a geração na fila e volta na hora. A conferência do pedido já foi feita por quem chama.
     *
     * @param work gera e grava; devolve as imagens novas (para saber se alguma foi para a revisão)
     * @throws ApiException 409 {@code novela_image_running} se a mesma imagem já está sendo gerada
     */
    public Job start(UUID ownerId, UUID bookId, String kind, UUID targetId, Supplier<List<UUID>> work) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now(clock);
        try {
            jdbc.sql("""
                            insert into novela.image_jobs (id, novela_id, kind, target_id, status, created_at)
                            values (:id, :novela, :kind, :target, 'running', :now)
                            """)
                    .param("id", id).param("novela", novelaId).param("kind", kind).param("target", targetId)
                    .param("now", Timestamp.from(now)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("novela_image_running", "Essa imagem já está sendo gerada. Espere terminar.",
                    Map.of()).causedBy(e);
        }
        Locale locale = LocaleContextHolder.getLocale();
        UUID universeId = reads.universeOf(ownerId, bookId);
        pool.submit(() -> run(id, universeId, locale, work));
        log.info("Imagem da novela na fila: {} {} ({})", kind, targetId, id);
        return new Job(id, kind, targetId, "running", null, null, false, now, null);
    }

    private void run(UUID id, UUID universeId, Locale locale, Supplier<List<UUID>> work) {
        LocaleContextHolder.setLocale(locale);
        try {
            List<UUID> images = work.get();
            List<UUID> made = images == null ? List.of() : images.stream().filter(java.util.Objects::nonNull).toList();
            boolean review = !inReview(universeId, made).isEmpty();
            finish(id, "done", null, made.isEmpty() ? null : made.getFirst(), review);
            if (review) {
                log.info("Imagem da novela {} foi para a revisão da equipe", id);
            }
        } catch (ApiException e) {
            finish(id, "failed", messages.getMessage(e.getMessageKey(), e.getArgs(), e.getMessage(), locale), null,
                    false);
            log.info("Imagem da novela {} não saiu ({})", id, e.getCode());
        } catch (RuntimeException e) {
            finish(id, "failed", messages.getMessage("novela_image_failed", null,
                    "Não deu para gerar a imagem agora. Tente de novo; nada foi descontado.", locale), null, false);
            log.warn("Imagem da novela {} falhou: {}", id, e.getMessage());
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    private void finish(UUID id, String status, String error, UUID imageId, boolean review) {
        jdbc.sql("""
                        update novela.image_jobs set status = :status, error = :error, image_id = :image,
                               in_review = :review, finished_at = :now
                         where id = :id and status = 'running'
                        """)
                .param("status", status).param("error", error).param("image", imageId).param("review", review)
                .param("now", Timestamp.from(Instant.now(clock))).param("id", id).update();
    }

    /** As gerações em andamento e as terminadas há pouco, e as imagens atuais da novela que esperam a revisão. */
    public Status status(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            return new Status(List.of(), List.of());
        }
        List<Job> jobs = jdbc.sql("""
                        select id, kind, target_id, status, error, image_id, in_review, created_at, finished_at
                          from novela.image_jobs
                         where novela_id = :novela and (status = 'running' or finished_at > :since)
                         order by created_at
                        """)
                .param("novela", novelaId).param("since", Timestamp.from(Instant.now(clock).minus(RECENT)))
                .query((rs, i) -> new Job(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getString(5), rs.getObject(6, UUID.class), rs.getBoolean(7),
                        rs.getTimestamp(8).toInstant(),
                        rs.getTimestamp(9) == null ? null : rs.getTimestamp(9).toInstant()))
                .list();
        List<UUID> current = jdbc.sql("""
                        select sheet_image_id from novela.cast_members where novela_id = :novela and sheet_image_id is not null
                        union select unnest(face_image_ids) from novela.cast_members where novela_id = :novela
                        union select sheet_image_id from novela.world_items where novela_id = :novela and sheet_image_id is not null
                        union select s.frame_image_id from novela.scenes s join novela.episodes e on e.id = s.episode_id
                         where e.novela_id = :novela and s.frame_image_id is not null
                        """)
                .param("novela", novelaId).query(UUID.class).list();
        return new Status(jobs, new ArrayList<>(inReview(reads.universeOf(ownerId, bookId), current)));
    }

    /** As imagens, entre as dadas, que a moderação mandou para a revisão da equipe e ainda esperam. */
    private Set<UUID> inReview(UUID universeId, List<UUID> imageIds) {
        if (universeId == null || imageIds.isEmpty()) {
            return Set.of();
        }
        Map<String, UUID> byUrl = new java.util.HashMap<>();
        for (UUID id : imageIds) {
            universes.imageUrl(universeId, id).ifPresent(url -> byUrl.put(url, id));
        }
        Set<UUID> pending = new LinkedHashSet<>();
        reviews.pendingAmong(byUrl.keySet()).forEach(url -> pending.add(byUrl.get(url)));
        return pending;
    }

    /** O servidor reiniciou: nenhuma geração continua rodando. */
    @EventListener(ApplicationReadyEvent.class)
    void interruptedOnStart() {
        failRunning(Instant.now(clock));
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void failStale() {
        failRunning(Instant.now(clock).minus(STALE));
    }

    private void failRunning(Instant before) {
        int failed = jdbc.sql("""
                        update novela.image_jobs set status = 'failed', finished_at = :now,
                               error = 'A geração foi interrompida. Gere de novo; nada foi descontado.'
                         where status = 'running' and created_at < :before
                        """)
                .param("now", Timestamp.from(Instant.now(clock))).param("before", Timestamp.from(before)).update();
        if (failed > 0) {
            log.warn("{} imagens da novela interrompidas viraram falha", failed);
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdown();
    }
}
