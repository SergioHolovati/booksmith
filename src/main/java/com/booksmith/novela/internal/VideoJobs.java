package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.video.VideoModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Acompanha os vídeos pedidos: a cada 15 segundos consulta o fornecedor; o pronto é baixado e guardado no nosso
 * armazenamento (o link do fornecedor expira). Pedido parado há mais de 20 minutos vira falha.
 */
@Slf4j
@Component
class VideoJobs {

    static final Duration GIVE_UP = Duration.ofMinutes(20);

    private final JdbcClient jdbc;
    private final VideoModel video;
    private final VideoStorage storage;
    private final VideoKeys keys;
    private final Clock clock;

    /** O custo de cada vídeo no livro-caixa (null nos testes). */
    private com.booksmith.common.costs.CostLedger ledger;
    private double usdPerSecond = 0.48;
    private String model = "?";

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLedger(com.booksmith.common.costs.CostLedger ledger,
                   @org.springframework.beans.factory.annotation.Value("${booksmith.novela.video.usd-per-second:0.48}") double usdPerSecond,
                   com.booksmith.novela.internal.video.VideoProperties properties) {
        this.ledger = ledger;
        this.usdPerSecond = usdPerSecond;
        this.model = properties.model();
    }

    /** Monta o filme dos episódios pedidos inteiros quando a última cena fica pronta (null nos testes). */
    private EpisodeVideos episodes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEpisodes(@org.springframework.context.annotation.Lazy EpisodeVideos episodes) {
        this.episodes = episodes;
    }

    VideoJobs(JdbcClient jdbc, VideoModel video, VideoStorage storage, VideoKeys keys, Clock clock) {
        this.keys = keys;
        this.jdbc = jdbc;
        this.video = video;
        this.storage = storage;
        this.clock = clock;
    }

    record Pending(UUID sceneId, UUID ownerId, String statusUrl, String responseUrl, Instant requestedAt,
                   boolean ownKey) {

        Pending(UUID sceneId, UUID ownerId, String statusUrl, String responseUrl, Instant requestedAt) {
            this(sceneId, ownerId, statusUrl, responseUrl, requestedAt, false);
        }
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 20_000)
    void poll() {
        List<Pending> pending = jdbc.sql("""
                        select s.id, n.owner_id, s.video_status_url, s.video_response_url, s.video_requested_at,
                               s.video_own_key
                          from novela.scenes s
                          join novela.episodes e on e.id = s.episode_id
                          join novela.novelas n on n.id = e.novela_id
                         where s.video_status = 'queued'
                         order by s.video_requested_at
                         limit 20
                        """)
                .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getBoolean(6)))
                .list();
        for (Pending job : pending) {
            try {
                check(job);
            } catch (RuntimeException e) {
                log.warn("Vídeo da cena {}: falha ao acompanhar ({})", job.sceneId(), e.getMessage());
            }
        }
        if (episodes != null) {
            try {
                episodes.assembleReady();
            } catch (RuntimeException e) {
                log.warn("Episódios inteiros: falha ao montar os filmes ({})", e.getMessage());
            }
        }
    }

    void check(Pending job) {
        String apiKey = null;
        if (job.ownKey()) {
            apiKey = keys.ownKey(job.ownerId()).orElse(null);
            if (apiKey == null) {
                finish(job.sceneId(), "failed", null,
                        "A sua chave da fal.ai foi removida antes de o vídeo ficar pronto. Cadastre de novo e refaça.");
                return;
            }
        }
        VideoModel.Check result = video.check(new VideoModel.Job(job.statusUrl(), job.responseUrl(), apiKey));
        switch (result.state()) {
            case "ready" -> {
                // A fal.ai cobra ao gerar, mesmo se a nossa moderação recusar depois
                charge(job);
                String url;
                try {
                    url = storage.store(job.ownerId(), result.bytes(), job.sceneId());
                } catch (ApiException e) {
                    switch (e.getCode()) {
                        // A moderação recusou: o autor muda a cena; o vídeo não foi guardado
                        case "video_blocked" -> finish(job.sceneId(), "moderated", null, e.getMessage());
                        // Não deu para conferir agora: fica na fila e tenta na próxima volta (até desistir)
                        case "video_tools_unavailable" -> giveUpIfLate(job);
                        default -> finish(job.sceneId(), "failed", null,
                                "O vídeo veio num formato que não dá para guardar. Tente de novo.");
                    }
                    return;
                }
                finish(job.sceneId(), "ready", url, null);
                log.info("Vídeo da cena {} pronto", job.sceneId());
            }
            case "failed", "moderated" -> {
                finish(job.sceneId(), result.state(), null, result.error());
                log.info("Vídeo da cena {}: {}", job.sceneId(), result.state());
            }
            default -> giveUpIfLate(job);
        }
    }

    private void charge(Pending job) {
        // O gerador de teste (ambiente local) não custa nada
        if (ledger == null || "fake".equals(video.provider())) {
            return;
        }
        int seconds = jdbc.sql("select coalesce(video_seconds, 0) from novela.scenes where id = :id")
                .param("id", job.sceneId()).query(Integer.class).optional().orElse(0);
        if (seconds > 0) {
            ledger.record("fal", model, "video", job.ownerId(), seconds, "seconds", seconds * usdPerSecond, job.ownKey());
        }
    }

    private void giveUpIfLate(Pending job) {
        if (job.requestedAt().plus(GIVE_UP).isBefore(Instant.now(clock))) {
            finish(job.sceneId(), "failed", null, "O gerador de vídeo demorou demais. Tente de novo.");
        }
    }

    private void finish(UUID sceneId, String state, String url, String error) {
        jdbc.sql("""
                        update novela.scenes set video_status = :state, video_url = coalesce(:url, video_url),
                               video_error = :error, video_status_url = null, video_response_url = null, updated_at = :now
                         where id = :id and video_status = 'queued'
                        """)
                .param("state", state).param("url", url).param("error", error)
                .param("now", Timestamp.from(Instant.now(clock))).param("id", sceneId).update();
    }
}
