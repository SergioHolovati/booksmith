package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import com.booksmith.media.api.ImageReviews;
import com.booksmith.universe.api.Universes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.MessageSource;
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

/**
 * A fila das imagens da novela (05/12/2026): rostos, folha de personagem, folha de cenário ou objeto e quadro da cena.
 * O pedido confere tudo na hora (o erro de validação volta como antes) e a geração, que leva de 20 segundos a um
 * minuto, roda em segundo plano. A tela consulta {@link #status} até a imagem sair e avisa quando ela foi para a
 * revisão da equipe ou foi recusada pela moderação. Desde 10/12/2026 a fila fica no Redis ({@link NovelaQueues}): o
 * pedido inteiro (quem, o quê, o que mudar) vai na linha do banco e a mensagem leva só o id, então o trabalho não se
 * perde se a API reiniciar e qualquer servidor pode gerar. Cada pessoa tem até {@link #MAX_PER_PERSON} na fila.
 */
@Slf4j
@Service
public class NovelaJobs {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    /** O que o plano libera (null nos testes de unidade: tudo). */
    private NovelaTiers tiers;

    @Autowired(required = false)
    void setTiers(NovelaTiers tiers) {
        this.tiers = tiers;
    }

    public static final String SHEET = "sheet";
    public static final String FACES = "faces";
    public static final String WORLD = "world";
    public static final String FRAME = "frame";

    /** Gerações ao mesmo tempo por servidor: o ilustrador tem a sua própria fila (2 por vez), estas só esperam a vez dela. */
    static final int WORKERS = 2;
    /** Na fila ou gerando, por pessoa: quem pede "gerar tudo" não ocupa a fila de todo mundo. */
    static final int MAX_PER_PERSON = 6;
    /** Gerando há mais que isto: perdida (a fila já teria retomado). Vira falha para o autor refazer. */
    static final Duration STALE = Duration.ofMinutes(15);
    /** Esperando a vez há mais que isto: a fila parou (o Redis caiu e voltou vazio). Vira falha. */
    static final Duration QUEUE_GIVE_UP = Duration.ofMinutes(60);
    /** As terminadas há menos que isto voltam na consulta, para a tela avisar e recarregar. */
    static final Duration RECENT = Duration.ofMinutes(10);

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final SceneVideos sceneVideos;
    private final NovelaWorld world;
    private final Universes universes;
    private final ImageReviews reviews;
    private final MessageSource messages;
    private final RedisQueue queue;
    private final Clock clock;

    NovelaJobs(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, SceneVideos sceneVideos, NovelaWorld world,
               Universes universes, ImageReviews reviews, MessageSource messages,
               @Qualifier(NovelaQueues.IMAGES) RedisQueue queue, Clock clock) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.sceneVideos = sceneVideos;
        this.world = world;
        this.universes = universes;
        this.reviews = reviews;
        this.messages = messages;
        this.queue = queue;
        this.clock = clock;
    }

    /**
     * O que gerar: o tipo, o alvo (personagem, cenário/objeto ou cena), o que mudar na imagem atual (vazio = do zero)
     * e, no quadro, a referência ({@code sheets} ou {@code portraits}; null = a da cena).
     */
    public record Request(String kind, UUID targetId, String change, String reference) {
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
     * @throws ApiException 402 {@code novela_images_plan} no plano sem imagens de referência; 409
     *                      {@code novela_image_running} se a mesma imagem já está sendo gerada; 429
     *                      {@code novela_images_busy} se a pessoa já tem {@link #MAX_PER_PERSON} na fila
     */
    public Job start(UUID ownerId, UUID bookId, Request request) {
        novelas.get(ownerId, bookId);
        // Grátis: a novela sai direto do texto, sem rosto, folha, cenário nem quadro
        if (tiers != null) {
            tiers.requireImages(ownerId);
        }
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        Integer waiting = jdbc.sql("select count(*) from novela.image_jobs where owner_id = :owner and status = 'running'")
                .param("owner", ownerId).query(Integer.class).single();
        if (waiting >= MAX_PER_PERSON) {
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "novela_images_busy",
                    "Você já tem %d imagens na fila. Espere algumas saírem e peça de novo.".formatted(MAX_PER_PERSON))
                    .withArgs(MAX_PER_PERSON);
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now(clock);
        try {
            jdbc.sql("""
                            insert into novela.image_jobs (id, novela_id, owner_id, book_id, kind, target_id, change,
                                                           reference, locale, status, created_at)
                            values (:id, :novela, :owner, :book, :kind, :target, :change, :reference, :locale,
                                    'running', :now)
                            """)
                    .param("id", id).param("novela", novelaId).param("owner", ownerId).param("book", bookId)
                    .param("kind", request.kind()).param("target", request.targetId())
                    .param("change", request.change()).param("reference", request.reference())
                    .param("locale", LocaleContextHolder.getLocale().toLanguageTag())
                    .param("now", Timestamp.from(now)).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("novela_image_running", "Essa imagem já está sendo gerada. Espere terminar.",
                    Map.of()).causedBy(e);
        }
        queue.add(Map.of("job", id.toString()));
        log.info("Imagem da novela na fila: {} {} ({})", request.kind(), request.targetId(), id);
        return new Job(id, request.kind(), request.targetId(), "running", null, null, false, now, null);
    }

    /** O pedido como está no banco (o dono, o livro e o que gerar). */
    private record Queued(UUID ownerId, UUID bookId, Request request, Locale locale) {
    }

    /** A vez da geração na fila ({@link NovelaQueues}): gera e grava; a que já terminou (ou desistiu) é ignorada. */
    void handle(RedisQueue.Message message) {
        UUID id = message.uuid("job");
        Queued job = id == null ? null : jdbc.sql("""
                        select owner_id, book_id, kind, target_id, change, reference, locale
                          from novela.image_jobs where id = :id and status = 'running' and owner_id is not null
                        """)
                .param("id", id)
                .query((rs, i) -> new Queued(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        new Request(rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6)),
                        rs.getString(7) == null ? Locale.forLanguageTag("pt-BR") : Locale.forLanguageTag(rs.getString(7))))
                .optional().orElse(null);
        if (job == null) {
            return;
        }
        jdbc.sql("update novela.image_jobs set started_at = :now where id = :id")
                .param("now", Timestamp.from(Instant.now(clock))).param("id", id).update();
        run(id, reads.universeOf(job.ownerId(), job.bookId()), job.locale(), () -> work(job));
    }

    /** Gera de verdade (as mesmas chamadas de antes da fila); devolve as imagens novas. */
    private List<UUID> work(Queued job) {
        UUID owner = job.ownerId();
        UUID book = job.bookId();
        Request r = job.request();
        return switch (r.kind()) {
            case SHEET -> List.of(novelas.generateSheet(owner, book, r.targetId(), r.change()).sheetImageId());
            case FACES -> novelas.generateFaces(owner, book, r.targetId()).cast().stream()
                    .filter(m -> m.characterId().equals(r.targetId()))
                    .flatMap(m -> m.faces().stream().map(NovelaService.Face::imageId)).toList();
            case FRAME -> List.of(sceneVideos.frame(owner, book, r.targetId(), r.reference(), r.change())
                    .frameImageId());
            case WORLD -> List.of(world.generateSheet(owner, book, r.targetId(), r.change()).sheetImageId());
            default -> throw new IllegalStateException("Tipo de imagem desconhecido: " + r.kind());
        };
    }

    private void run(UUID id, UUID universeId, Locale locale, java.util.function.Supplier<List<UUID>> work) {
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

    /**
     * A geração perdida vira falha: gerando há mais de {@link #STALE} (a fila já a teria retomado) ou esperando a vez há
     * mais de {@link #QUEUE_GIVE_UP}. Roda em todo servidor; a atualização é a mesma, não importa quem chega antes.
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void failStale() {
        RunAlone.run(runAlone, "novela-imagens-perdidas", Duration.ofMinutes(5), this::failStaleHere);
    }

    private void failStaleHere() {
        Instant now = Instant.now(clock);
        int failed = jdbc.sql("""
                        update novela.image_jobs set status = 'failed', finished_at = :now,
                               error = 'A geração foi interrompida. Gere de novo; nada foi descontado.'
                         where status = 'running'
                           and (started_at < :stale or (started_at is null and created_at < :queued))
                        """)
                .param("now", Timestamp.from(now)).param("stale", Timestamp.from(now.minus(STALE)))
                .param("queued", Timestamp.from(now.minus(QUEUE_GIVE_UP))).update();
        if (failed > 0) {
            log.warn("{} imagens da novela interrompidas viraram falha", failed);
        }
    }
}
