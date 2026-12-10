package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.video.VideoModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Acompanha os vídeos pedidos: a cada 15 segundos consulta o fornecedor (fal.ai); o pronto é baixado e guardado no nosso
 * armazenamento (o link do fornecedor expira). Pedido parado há mais de 20 minutos vira falha.
 */
@Slf4j
@Component
class VideoJobs {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    static final Duration GIVE_UP = Duration.ofMinutes(20);

    private final JdbcClient jdbc;
    private final VideoModel video;
    @org.springframework.beans.factory.annotation.Value("${booksmith.novela.video.usd-per-second:0.48}")
    private double usdPerSecond = 0.48;
    private final VideoStorage storage;
    private final VideoKeys keys;
    private final Clock clock;

    /** O custo de cada vídeo no livro-caixa (null nos testes). */
    private com.booksmith.common.costs.CostLedger ledger;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLedger(com.booksmith.common.costs.CostLedger ledger) {
        this.ledger = ledger;
    }

    /** Monta o filme dos episódios pedidos inteiros quando a última cena fica pronta (null nos testes). */
    private EpisodeVideos episodes;

    /** Pede as cenas que esperavam a anterior (continuidade); null nos testes. */
    private SceneVideos sceneVideos;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSceneVideos(@org.springframework.context.annotation.Lazy SceneVideos sceneVideos) {
        this.sceneVideos = sceneVideos;
    }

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

    /** {@code provider}: quem fez o vídeo (sempre {@code fal}; a coluna vem de quando havia dois). */
    /** {@code adults}: só adultos na cena quando o vídeo foi pedido (a moderação é menos rígida com decote). */
    record Pending(UUID sceneId, UUID ownerId, String statusUrl, String responseUrl, Instant requestedAt,
                   boolean ownKey, String provider, boolean adults) {

        Pending(UUID sceneId, UUID ownerId, String statusUrl, String responseUrl, Instant requestedAt,
                boolean ownKey, String provider) {
            this(sceneId, ownerId, statusUrl, responseUrl, requestedAt, ownKey, provider, false);
        }

        Pending(UUID sceneId, UUID ownerId, String statusUrl, String responseUrl, Instant requestedAt) {
            this(sceneId, ownerId, statusUrl, responseUrl, requestedAt, false, SceneVideos.PROVIDER);
        }
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 20_000)
    void poll() {
        RunAlone.run(runAlone, "novela-videos", Duration.ofMinutes(10), this::pollHere);
    }

    private void pollHere() {
        List<Pending> pending = jdbc.sql("""
                        select s.id, n.owner_id, s.video_status_url, s.video_response_url, s.video_requested_at,
                               s.video_own_key, coalesce(s.video_provider, 'fal'), s.video_adults
                          from novela.scenes s
                          join novela.episodes e on e.id = s.episode_id
                          join novela.novelas n on n.id = e.novela_id
                         where s.video_status = 'queued' and s.video_status_url is not null
                         order by s.video_requested_at
                         limit 20
                        """)
                .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getBoolean(6), rs.getString(7),
                        rs.getBoolean(8)))
                .list();
        for (Pending job : pending) {
            try {
                check(job);
            } catch (RuntimeException e) {
                log.warn("Vídeo da cena {}: falha ao acompanhar ({})", job.sceneId(), e.getMessage());
            }
        }
        startWaiting();
        if (episodes != null) {
            try {
                episodes.assembleReady();
            } catch (RuntimeException e) {
                log.warn("Episódios inteiros: falha ao montar os filmes ({})", e.getMessage());
            }
        }
    }

    /**
     * As cenas que esperavam a anterior: quando ela termina (pronta, recusada ou com falha) ou some, pede o vídeo; a
     * continuidade só entra se a anterior ficou pronta. Erro no pedido (sem saldo, quadro apagado) vira falha da cena.
     */
    void startWaiting() {
        if (sceneVideos == null) {
            return;
        }
        record Waiting(UUID sceneId, UUID ownerId, UUID bookId) {
        }
        List<Waiting> waiting = jdbc.sql("""
                        select s.id, n.owner_id, n.book_id
                          from novela.scenes s
                          join novela.episodes e on e.id = s.episode_id
                          join novela.novelas n on n.id = e.novela_id
                          left join novela.scenes a on a.id = s.video_after
                         where s.video_status = 'queued' and s.video_status_url is null
                           and (a.id is null or a.video_status is distinct from 'queued')
                         order by s.video_requested_at
                         limit 10
                        """)
                .query((rs, i) -> new Waiting(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class)))
                .list();
        for (Waiting w : waiting) {
            try {
                sceneVideos.startWaiting(w.ownerId(), w.bookId(), w.sceneId());
            } catch (ApiException e) {
                if ("video_busy".equals(e.getCode())) {
                    // Fila cheia no fornecedor: tenta na próxima volta
                    continue;
                }
                finish(w.sceneId(), "failed", null, e.getMessage());
                log.info("Cena {} esperava a anterior e não pôde ser pedida ({})", w.sceneId(), e.getCode());
            } catch (RuntimeException e) {
                log.warn("Cena {}: falha ao pedir depois da anterior ({})", w.sceneId(), e.getMessage());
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
        if (!SceneVideos.PROVIDER.equals(job.provider())) {
            // Vídeo pedido a um gerador que saiu (o Higgsfield, até 05/12/2026): não há onde consultar
            finish(job.sceneId(), "failed", null, "O gerador deste vídeo foi desligado antes de ficar pronto. Refaça.");
            return;
        }
        VideoModel.Check result = video.check(new VideoModel.Job(job.statusUrl(), job.responseUrl(), apiKey));
        switch (result.state()) {
            case "ready" -> {
                // A fal.ai cobra ao gerar, mesmo se a nossa moderação recusar depois
                charge(job);
                String url;
                try {
                    url = storage.store(job.ownerId(), result.bytes(), job.sceneId(), job.adults());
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
        String resolution = jdbc.sql("select video_resolution from novela.scenes where id = :id")
                .param("id", job.sceneId()).query(String.class).optional().orElse(null);
        // O rascunho em 480p custa ~45% do 720p (Seedance 2.5, tabela de 12/2026)
        double factor = SceneVideos.DRAFT_RESOLUTION.equals(resolution) ? DRAFT_COST_FACTOR : 1.0;
        if (seconds > 0) {
            ledger.record(video.provider(), video.model(), "video", job.ownerId(), seconds, "seconds",
                    seconds * usdPerSecond * factor, job.ownKey());
        }
    }

    static final double DRAFT_COST_FACTOR = 0.45;

    private void giveUpIfLate(Pending job) {
        if (job.requestedAt().plus(GIVE_UP).isBefore(Instant.now(clock))) {
            finish(job.sceneId(), "failed", null, "O gerador de vídeo demorou demais. Tente de novo.");
        }
    }

    /** O saldo pré-pago (null nos testes de unidade = desligado). */
    private com.booksmith.billing.api.Wallet wallet;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWallet(com.booksmith.billing.api.Wallet wallet) {
        this.wallet = wallet;
    }

    private void finish(UUID sceneId, String state, String url, String error) {
        UUID hold = jdbc.sql("select video_hold_id from novela.scenes where id = :id and video_status = 'queued'")
                .param("id", sceneId).query(UUID.class).optional().orElse(null);
        jdbc.sql("""
                        update novela.scenes set video_status = :state, video_url = coalesce(:url, video_url),
                               video_error = :error, video_status_url = null, video_response_url = null, video_after = null,
                               video_hold_id = null, updated_at = :now
                         where id = :id and video_status = 'queued'
                        """)
                .param("state", state).param("url", url).param("error", error)
                .param("now", Timestamp.from(Instant.now(clock))).param("id", sceneId).update();
        // Pronto cobra; falha ou recusa da moderação devolve os créditos
        if (hold != null && wallet != null) {
            if ("ready".equals(state)) {
                wallet.capture(hold);
            } else {
                wallet.release(hold);
            }
        }
    }
}
