package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.novela.internal.NovelaModel.Episode;
import com.booksmith.novela.internal.NovelaModel.Scene;
import com.booksmith.novela.internal.NovelaModel.Script;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.novela.internal.video.VideoProviders;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O episódio inteiro de uma vez: pede o vídeo de todas as cenas que ainda não têm e, quando a última fica pronta, monta
 * o filme do episódio sozinho. Por baixo continua cena a cena (o gerador faz no máximo ~15 s por pedido, e cada cena
 * passa pela moderação e pode ser refeita sozinha); o que muda é que o autor pede e confirma o custo uma vez só.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EpisodeVideos {

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final SceneVideos sceneVideos;
    private final NovelaFilms films;
    private final VideoProviders providers;
    private final Clock clock;

    /** As cenas do episódio que ainda precisam de vídeo (nem prontas, nem sendo feitas). */
    static List<Scene> missing(Episode episode) {
        return episode.scenes().stream()
                .filter(s -> !"ready".equals(s.videoState()) && !"queued".equals(s.videoState())).toList();
    }

    /**
     * Pede o vídeo de cada cena que falta e marca o episódio para virar filme quando todas estiverem prontas.
     *
     * @param expected quantas cenas o autor viu na confirmação (e o custo que aceitou); se o roteiro mudou desde então,
     *                 recusa em vez de gastar diferente do combinado
     */
    public Script requestEpisode(UUID ownerId, UUID bookId, UUID episodeId, int expected) {
        return requestEpisode(ownerId, bookId, episodeId, expected, null);
    }

    /**
     * Idem; com {@code change}, refaz o episódio inteiro ajustando o vídeo pronto de cada cena (o vídeo atual vai como
     * referência e muda só o que o autor pediu, como na imagem) e monta o filme de novo. Pede todas as cenas prontas.
     */
    public Script requestEpisode(UUID ownerId, UUID bookId, UUID episodeId, int expected, String change) {
        return requestEpisode(ownerId, bookId, episodeId, expected, change, null);
    }

    /** Idem, no gerador escolhido ({@code fal} ou {@code higgsfield}; ver {@link SceneVideos#requestVideo}). */
    public Script requestEpisode(UUID ownerId, UUID bookId, UUID episodeId, int expected, String change,
                                 String provider) {
        return requestEpisode(ownerId, bookId, episodeId, expected, change, provider, null);
    }

    /** Idem, na qualidade escolhida ({@code final} ou {@code draft}, o rascunho em 480p). */
    public Script requestEpisode(UUID ownerId, UUID bookId, UUID episodeId, int expected, String change,
                                 String provider, String quality) {
        String resolution = SceneVideos.resolutionOf(quality);
        String name = providers.require(provider);
        VideoModel video = providers.get(name);
        boolean redo = change != null && !change.isBlank();
        String what = redo ? sceneVideos.requireChange(change, true) : null;
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        reads.requireEpisode(novelaId, episodeId);
        Episode episode = reads.script(ownerId, bookId).episodes().stream()
                .filter(e -> e.id().equals(episodeId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("novela_episode_not_found", "Episódio não encontrado."));
        if (episode.scenes().isEmpty() || episode.scenes().size() > NovelaModel.MAX_FILM_SCENES) {
            throw ApiException.unprocessable("novela_episode_size",
                            "O episódio inteiro vai de 1 a %d cenas.".formatted(NovelaModel.MAX_FILM_SCENES))
                    .withArgs(NovelaModel.MAX_FILM_SCENES);
        }
        if (redo && !episode.scenes().stream().allMatch(s -> "ready".equals(s.videoState()))) {
            throw ApiException.unprocessable("novela_episode_not_ready",
                    "Para refazer o episódio com uma mudança, todas as cenas precisam ter o vídeo pronto.");
        }
        List<Scene> todo = redo ? episode.scenes() : missing(episode);
        long unapproved = todo.stream().filter(s -> !s.frameApproved()).count();
        if (unapproved > 0) {
            throw ApiException.unprocessable("novela_episode_frames_pending",
                    "Aprove o quadro de todas as cenas antes: faltam %d.".formatted(unapproved)).withArgs(unapproved);
        }
        if (todo.size() != expected) {
            throw ApiException.conflict("novela_episode_changed",
                    "O episódio mudou desde a confirmação. Confira o custo de novo.", Map.of("scenes", todo.size()));
        }
        if (!todo.isEmpty()) {
            String apiKey = sceneVideos.keyFor(ownerId, name);
            if (video.outOfCredit(apiKey)) {
                throw apiKey == null ? VideoModel.noCredit() : VideoModel.noOwnCredit();
            }
            // Saldo pré-pago: o episódio inteiro precisa caber antes de pedir a primeira cena
            if (apiKey == null) {
                long total = 0;
                for (Scene scene : todo) {
                    int seconds = redo ? video.seconds()
                            : video.lengthOf(scene.seconds() == null ? 0 : scene.seconds());
                    total += sceneVideos.walletPrice(ownerId, name, resolution, seconds, redo);
                }
                sceneVideos.requireBalance(ownerId, total);
            }
        }
        // Marca antes de pedir: se a última cena ficar pronta muito rápido, o filme ainda sai
        jdbc.sql("update novela.episodes set film_wanted_at = :now, updated_at = :now where id = :id")
                .param("now", now()).param("id", episodeId).update();
        int asked = 0;
        // Continuidade (só no Higgsfield): a cena no mesmo cenário da anterior espera o vídeo dela ficar pronto
        boolean chain = !redo && VideoProviders.HIGGSFIELD.equals(name) && video.canContinue();
        for (Scene scene : todo) {
            try {
                SceneVideos.Previous previous = chain ? sceneVideos.previousOf(scene.id()).orElse(null) : null;
                if (previous != null && "queued".equals(previous.videoState())
                        && sceneVideos.continues(bookId, scene, previous)) {
                    sceneVideos.queueAfter(scene.id(), previous.id(), name, resolution);
                } else {
                    sceneVideos.requestVideo(ownerId, bookId, scene.id(), what, redo, name, quality);
                }
                asked++;
            } catch (ApiException e) {
                // As que já foram pedidas continuam (e o filme sai quando o autor refizer a que parou); se nenhuma
                // foi, não fica marca à toa
                log.info("Episódio {}: parou na cena {} depois de {} pedidas ({})", episodeId, scene.position(), asked,
                        e.getCode());
                if (asked == 0) {
                    unmark(episodeId);
                }
                throw e;
            }
        }
        log.info("Episódio {}: {} vídeos pedidos de uma vez ({}, {} s cada{})", episodeId, asked, name, video.seconds(),
                redo ? ", ajustando os prontos" : "");
        assembleReady();
        return reads.script(ownerId, bookId);
    }

    /** Desiste de montar o filme sozinho (os vídeos pedidos continuam). */
    public Script cancelFilm(UUID ownerId, UUID bookId, UUID episodeId) {
        novelas.get(ownerId, bookId);
        reads.requireEpisode(reads.novelaId(bookId), episodeId);
        jdbc.sql("update novela.episodes set film_wanted_at = null, updated_at = :now where id = :id")
                .param("now", now()).param("id", episodeId).update();
        return reads.script(ownerId, bookId);
    }

    /** Um episódio marcado com todas as cenas prontas. */
    record Done(UUID episodeId, UUID ownerId, UUID bookId, int number, String title, List<UUID> sceneIds) {
    }

    /**
     * Monta o filme dos episódios marcados que já têm todas as cenas prontas. Roda a cada volta do {@link VideoJobs};
     * com outro filme sendo montado na novela, espera a próxima volta.
     */
    void assembleReady() {
        List<Done> done = jdbc.sql("""
                        select e.id, n.owner_id, n.book_id, e.number, e.title,
                               array(select s.id from novela.scenes s where s.episode_id = e.id order by s.position)
                          from novela.episodes e join novela.novelas n on n.id = e.novela_id
                         where e.film_wanted_at is not null
                           and exists(select 1 from novela.scenes s where s.episode_id = e.id)
                           and not exists(select 1 from novela.scenes s where s.episode_id = e.id
                                             and (s.video_status is distinct from 'ready' or s.video_url is null))
                         limit 10
                        """)
                .query((rs, i) -> new Done(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getInt(4), rs.getString(5),
                        java.util.Arrays.stream((Object[]) rs.getArray(6).getArray())
                                .map(v -> v instanceof UUID u ? u : UUID.fromString(v.toString())).toList()))
                .list();
        for (Done episode : done) {
            if (episode.sceneIds().size() > NovelaModel.MAX_FILM_SCENES) {
                unmark(episode.episodeId());
                continue;
            }
            try {
                films.createFilm(episode.ownerId(), episode.bookId(), title(episode.number(), episode.title()),
                        episode.sceneIds());
                unmark(episode.episodeId());
                log.info("Episódio {}: todas as cenas prontas, filme pedido", episode.episodeId());
            } catch (ApiException e) {
                if ("film_running".equals(e.getCode())) {
                    continue; // outro filme na novela: tenta na próxima volta
                }
                log.warn("Episódio {}: o filme não saiu ({}); fica para o autor montar", episode.episodeId(),
                        e.getCode());
                unmark(episode.episodeId());
            }
        }
    }

    /** "Ep. 2 · O farol" (sem palavra de um idioma só: o mesmo nome serve em português e em inglês). */
    static String title(int number, String title) {
        String name = title == null || title.isBlank() ? "" : " · " + title.strip();
        return ("Ep. " + number + name).substring(0, Math.min(80, ("Ep. " + number + name).length()));
    }

    private void unmark(UUID episodeId) {
        jdbc.sql("update novela.episodes set film_wanted_at = null where id = :id").param("id", episodeId).update();
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
