package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.NovelaModel.Film;
import com.booksmith.novela.internal.video.VideoModel;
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
public class NovelaFilms {

    private static final int MAX_TITLE = 80;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM HH:mm")
            .withZone(ZoneId.of("America/Sao_Paulo"));

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final VideoModel video;
    private final VideoStorage videos;
    private final RedisQueue queue;
    private final FilmNotices notices;
    private final Clock clock;

    NovelaFilms(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, VideoModel video, VideoStorage videos,
                @org.springframework.beans.factory.annotation.Qualifier(NovelaQueues.FILMS) RedisQueue queue,
                FilmNotices notices, Clock clock) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.video = video;
        this.videos = videos;
        this.queue = queue;
        this.notices = notices;
        this.clock = clock;
    }

    /** Como terminou a vez do filme na fila: pronto, falhou de vez, ou falhou e vale tentar de novo. */
    enum Outcome { READY, FAILED, RETRY }

    /** Tentativas de montar o mesmo filme (o montador ocupado ou fora do ar conta como uma). */
    static final int MAX_ATTEMPTS = 3;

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
        enqueue(filmId, 1);
        log.info("Filme {} na fila: {} cenas, {} s", filmId, ids.size(), seconds);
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

    /**
     * O acabamento do filme: o de cinema no estilo filmado (realista), o leve nos de animação, nenhum se o autor
     * desligou.
     */
    VideoStorage.Finish finishOf(UUID novelaId) {
        return jdbc.sql("select style, film_finish from novela.novelas where id = :id").param("id", novelaId)
                .query((rs, i) -> finishFor(rs.getString(1), rs.getBoolean(2))).optional()
                .orElse(VideoStorage.Finish.NONE);
    }

    static VideoStorage.Finish finishFor(String style, boolean on) {
        if (!on) {
            return VideoStorage.Finish.NONE;
        }
        return "realistic".equals(style) || style == null ? VideoStorage.Finish.CINEMA : VideoStorage.Finish.SOFT;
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

    private void enqueue(UUID filmId, int attempt) {
        queue.add(Map.of("film", filmId.toString(), "attempt", Integer.toString(attempt)));
    }

    /** A vez do filme na fila: monta e, se falhou e ainda dá para tentar, volta para o fim da fila. */
    void handle(RedisQueue.Message message) {
        UUID filmId = message.uuid("film");
        int attempt = message.number("attempt", 1);
        if (filmId != null && render(filmId, attempt) == Outcome.RETRY) {
            enqueue(filmId, attempt + 1);
        }
    }

    /** O filme como está no banco, com o dono e o livro (para o aviso). */
    private record Queued(UUID novelaId, UUID ownerId, UUID bookId, String title, List<UUID> sceneIds,
                          String status) {
    }

    /**
     * A montagem ({@link #handle}): baixa as cenas, monta no ffmpeg isolado e guarda. Filme apagado ou
     * que já terminou sai da fila sem fazer nada. No fim (pronto ou falha de vez), o autor recebe o aviso por e-mail.
     */
    Outcome render(UUID filmId, int attempt) {
        Queued film = queued(filmId);
        if (film == null || !"rendering".equals(film.status())) {
            return Outcome.FAILED;
        }
        // Começou agora: o prazo de "montagem perdida" conta daqui, não de quando entrou na fila
        jdbc.sql("update novela.films set updated_at = :now where id = :id").param("now", now()).param("id", filmId)
                .update();
        Map<UUID, ReadyScene> ready = readyScenes(film.novelaId(), film.sceneIds());
        if (ready.size() != film.sceneIds().size()) {
            return finish(film, filmId, null,
                    "Uma das cenas escolhidas não tem mais o vídeo pronto. Escolha as cenas de novo.");
        }
        List<VideoStorage.FilmScene> scenes = film.sceneIds().stream()
                .map(id -> new VideoStorage.FilmScene(ready.get(id).videoUrl(), ready.get(id).caption())).toList();
        try {
            return finish(film, filmId, videos.film(film.ownerId(), scenes, finishOf(film.novelaId())), null);
        } catch (ApiException e) {
            boolean temporary = e.getStatus().is5xxServerError();
            if (temporary && attempt < MAX_ATTEMPTS) {
                log.warn("Filme {}: tentativa {} falhou ({}), volta para a fila", filmId, attempt, e.getCode());
                return Outcome.RETRY;
            }
            return finish(film, filmId, null, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Filme {}: a montagem falhou (tentativa {})", filmId, attempt, e);
            if (attempt < MAX_ATTEMPTS) {
                return Outcome.RETRY;
            }
            return finish(film, filmId, null, "Não deu para montar o filme agora. Tente de novo.");
        }
    }

    private Outcome finish(Queued film, UUID filmId, String url, String error) {
        jdbc.sql("""
                        update novela.films set status = :status, url = :url, error = :error, updated_at = :now
                         where id = :id
                        """)
                .param("status", url == null ? "failed" : "ready").param("url", url).param("error", error)
                .param("now", now()).param("id", filmId).update();
        log.info("Filme {}: {}", filmId, url == null ? "falhou" : "pronto");
        notices.finished(film.ownerId(), film.bookId(), film.title(), url != null);
        return url == null ? Outcome.FAILED : Outcome.READY;
    }

    private Queued queued(UUID filmId) {
        return jdbc.sql("""
                        select f.novela_id, n.owner_id, n.book_id, f.title, f.scene_ids, f.status
                          from novela.films f join novela.novelas n on n.id = f.novela_id
                         where f.id = :id
                        """)
                .param("id", filmId)
                .query((rs, i) -> new Queued(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getString(4),
                        List.of((UUID[]) rs.getArray(5).getArray()), rs.getString(6)))
                .optional().orElse(null);
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
