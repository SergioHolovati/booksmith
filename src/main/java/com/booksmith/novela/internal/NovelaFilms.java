package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.NovelaModel.Film;
import com.booksmith.novela.internal.video.VideoModel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Os filmes: as cenas prontas que o autor escolheu, juntas num vídeo só (montado no ffmpeg isolado). */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelaFilms {

    private static final int MAX_TITLE = 80;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM HH:mm")
            .withZone(ZoneId.of("America/Sao_Paulo"));

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final VideoModel video;
    private final VideoStorage videos;
    private final Clock clock;

    /** Uma cena pronta para o filme. */
    private record ReadyScene(UUID id, String videoUrl, String caption, double seconds) {
    }

    /**
     * Monta um filme com as cenas prontas escolhidas, na ordem dada (de qualquer episódio). A montagem roda em segundo
     * plano no ffmpeg isolado (não gasta com o fornecedor de vídeo); consulte o roteiro até ficar pronto.
     *
     * @param title vazio = "Filme" com a data
     */
    public Film createFilm(UUID ownerId, UUID bookId, String title, List<UUID> sceneIds) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        List<UUID> ids = sceneIds == null ? List.of() : sceneIds.stream().distinct().toList();
        if (novelaId == null || ids.isEmpty() || ids.size() > NovelaModel.MAX_FILM_SCENES) {
            throw ApiException.unprocessable("film_scenes_invalid",
                    "Escolha de 1 a %d cenas com o vídeo pronto.".formatted(NovelaModel.MAX_FILM_SCENES))
                    .withMessageKey("film_scenes_invalid.1").withArgs(NovelaModel.MAX_FILM_SCENES);
        }
        Map<UUID, ReadyScene> ready = readyScenes(novelaId, ids);
        if (ready.size() != ids.size()) {
            throw ApiException.unprocessable("film_scenes_invalid",
                    "Só entram no filme cenas desta novela com o vídeo pronto.").withMessageKey("film_scenes_invalid.2");
        }
        if (rendering(novelaId)) {
            throw ApiException.conflict("film_running", "Já tem um filme sendo montado. Espere ele ficar pronto.", Map.of());
        }
        List<VideoStorage.FilmScene> scenes = ids.stream()
                .map(id -> new VideoStorage.FilmScene(ready.get(id).videoUrl(), ready.get(id).caption())).toList();
        double seconds = ids.stream().mapToDouble(id -> ready.get(id).seconds()).sum();
        String name = title == null || title.isBlank() ? "Filme de " + WHEN.format(Instant.now(clock)) : title.strip();
        if (name.length() > MAX_TITLE) {
            name = name.substring(0, MAX_TITLE);
        }
        UUID filmId = UUID.randomUUID();
        jdbc.sql("""
                        insert into novela.films (id, novela_id, title, scene_ids, status, seconds, created_at, updated_at)
                        values (:id, :novela, :title, :scenes, 'rendering', :seconds, :now, :now)
                        """)
                .param("id", filmId).param("novela", novelaId).param("title", name)
                .param("scenes", ids.toArray(new UUID[0])).param("seconds", seconds).param("now", now()).update();
        Thread.ofVirtual().name("film-" + filmId).start(() -> render(ownerId, filmId, scenes));
        log.info("Filme {} pedido: {} cenas, {} s", filmId, ids.size(), seconds);
        return reads.film(novelaId, filmId);
    }

    /** Apaga o filme (e o arquivo). As cenas continuam. */
    @Transactional
    public void deleteFilm(UUID ownerId, UUID bookId, UUID filmId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        Film film = novelaId == null ? null : reads.film(novelaId, filmId);
        if (film == null) {
            throw ApiException.notFound("film_not_found", "Filme não encontrado.");
        }
        jdbc.sql("delete from novela.films where id = :id").param("id", filmId).update();
        if (film.url() != null) {
            videos.delete(film.url());
        }
    }

    private Map<UUID, ReadyScene> readyScenes(UUID novelaId, List<UUID> ids) {
        Map<UUID, ReadyScene> ready = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.id, s.video_url, s.narration, s.video_seconds
                          from novela.scenes s join novela.episodes e on e.id = s.episode_id
                         where e.novela_id = :novela and s.id = any(:ids) and s.video_status = 'ready'
                           and s.video_url is not null
                        """)
                .param("novela", novelaId).param("ids", ids.toArray(new UUID[0]))
                .query((rs, i) -> new ReadyScene(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4) == null ? video.seconds() : rs.getInt(4)))
                .list().forEach(scene -> ready.put(scene.id(), scene));
        return ready;
    }

    /** Já tem um filme sendo montado (e ainda não desistimos dele). */
    private boolean rendering(UUID novelaId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                        select exists(select 1 from novela.films where novela_id = :novela and status = 'rendering'
                                         and updated_at > :limit)
                        """)
                .param("novela", novelaId)
                .param("limit", Timestamp.from(Instant.now(clock).minus(NovelaReads.FILM_GIVE_UP)))
                .query(Boolean.class).single());
    }

    private void render(UUID ownerId, UUID filmId, List<VideoStorage.FilmScene> scenes) {
        String url = null;
        String error = null;
        try {
            url = videos.film(ownerId, scenes);
        } catch (ApiException e) {
            error = e.getMessage();
        } catch (RuntimeException e) {
            log.error("Filme {}: a montagem falhou", filmId, e);
            error = "Não deu para montar o filme agora. Tente de novo.";
        }
        jdbc.sql("""
                        update novela.films set status = :status, url = :url, error = :error, updated_at = :now
                         where id = :id
                        """)
                .param("status", url == null ? "failed" : "ready").param("url", url).param("error", error)
                .param("now", now()).param("id", filmId).update();
        log.info("Filme {}: {}", filmId, url == null ? "falhou" : "pronto");
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
