package com.booksmith.novela.internal;

import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.NovelaModel.Script;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Organizar o roteiro: apagar e mover episódios e cenas. Apagar leva junto os vídeos das cenas; os quadros ficam na
 * galeria e os filmes já montados continuam.
 */
@Slf4j
@Service
public class NovelaOrganizer {

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final VideoStorage videos;
    private final Clock clock;
    private final TransactionTemplate tx;

    NovelaOrganizer(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, VideoStorage videos, Clock clock,
                    PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.videos = videos;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Apaga o roteiro inteiro (episódios, cenas e os vídeos delas); quadros ficam na galeria e filmes continuam. */
    public Script deleteScript(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            return reads.script(ownerId, bookId);
        }
        List<String> clips = tx.execute(status -> {
            List<String> urls = jdbc.sql("""
                            select s.video_url from novela.scenes s join novela.episodes e on e.id = s.episode_id
                             where e.novela_id = :novela and s.video_url is not null
                            """)
                    .param("novela", novelaId).query(String.class).list();
            jdbc.sql("delete from novela.episodes where novela_id = :novela").param("novela", novelaId).update();
            return urls;
        });
        deleteClips(clips);
        log.info("Roteiro da novela do livro {} apagado ({} vídeos)", bookId, clips.size());
        return reads.script(ownerId, bookId);
    }

    /** Apaga o episódio e as cenas dele. Os outros episódios são renumerados na ordem em que estão. */
    public Script deleteEpisode(UUID ownerId, UUID bookId, UUID episodeId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        List<String> clips = tx.execute(status -> {
            reads.requireEpisode(novelaId, episodeId);
            List<String> urls = jdbc.sql("""
                            select video_url from novela.scenes where episode_id = :episode and video_url is not null
                            """)
                    .param("episode", episodeId).query(String.class).list();
            jdbc.sql("delete from novela.episodes where id = :id").param("id", episodeId).update();
            order(novelaId, reads.episodeIds(novelaId));
            return urls;
        });
        deleteClips(clips);
        return reads.script(ownerId, bookId);
    }

    /** Apaga a cena (e o vídeo dela); as outras do episódio fecham o espaço. */
    public Script deleteScene(UUID ownerId, UUID bookId, UUID sceneId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        String clip = tx.execute(status -> {
            UUID episodeId = reads.episodeOf(novelaId, sceneId);
            String url = jdbc.sql("select video_url from novela.scenes where id = :id").param("id", sceneId)
                    .query(String.class).optional().orElse(null);
            jdbc.sql("delete from novela.scenes where id = :id").param("id", sceneId).update();
            place(episodeId, reads.sceneIds(episodeId));
            return url;
        });
        deleteClips(clip == null ? List.of() : List.of(clip));
        return reads.script(ownerId, bookId);
    }

    /**
     * Leva o episódio para a posição dada (1 = o primeiro). Escrever um capítulo de novo volta os episódios para a
     * ordem do livro.
     */
    public Script moveEpisode(UUID ownerId, UUID bookId, UUID episodeId, int position) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        tx.executeWithoutResult(status -> {
            reads.requireEpisode(novelaId, episodeId);
            order(novelaId, moved(reads.episodeIds(novelaId), episodeId, position));
        });
        return reads.script(ownerId, bookId);
    }

    /** Leva a cena para a posição dada dentro do episódio (1 = a primeira). */
    public Script moveScene(UUID ownerId, UUID bookId, UUID sceneId, int position) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        tx.executeWithoutResult(status -> {
            UUID episodeId = reads.episodeOf(novelaId, sceneId);
            place(episodeId, moved(reads.sceneIds(episodeId), sceneId, position));
        });
        return reads.script(ownerId, bookId);
    }

    /** A lista com o item na posição pedida (1 = o primeiro; fora da faixa vai para a ponta). */
    static List<UUID> moved(List<UUID> ids, UUID id, int position) {
        List<UUID> out = new ArrayList<>(ids);
        out.remove(id);
        out.add(Math.clamp(position - 1L, 0, out.size()), id);
        return out;
    }

    /** Numera 1, 2, 3… nessa ordem (passa por números negativos por causa do único por novela). */
    private void order(UUID novelaId, List<UUID> ids) {
        jdbc.sql("update novela.episodes set number = -number where novela_id = :novela").param("novela", novelaId)
                .update();
        int number = 1;
        for (UUID id : ids) {
            jdbc.sql("update novela.episodes set number = :n, updated_at = :now where id = :id")
                    .param("n", number++).param("now", now()).param("id", id).update();
        }
    }

    private void place(UUID episodeId, List<UUID> ids) {
        jdbc.sql("update novela.scenes set position = -position where episode_id = :episode")
                .param("episode", episodeId).update();
        int position = 1;
        for (UUID id : ids) {
            jdbc.sql("update novela.scenes set position = :p, updated_at = :now where id = :id")
                    .param("p", position++).param("now", now()).param("id", id).update();
        }
    }

    private void deleteClips(List<String> urls) {
        for (String url : urls) {
            try {
                videos.delete(url);
            } catch (RuntimeException e) {
                log.warn("Vídeo de cena apagada ficou no armazenamento: {}", e.getMessage());
            }
        }
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
