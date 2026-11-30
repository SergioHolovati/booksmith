package com.booksmith.novela.internal;

import com.booksmith.assist.api.NovelaScripts;
import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.universe.api.Universes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Roteiro, storyboard e vídeo da novela. O caminho de cada cena: o roteiro (a IA escreve, o autor edita), o quadro
 * (uma imagem vertical com as folhas aprovadas do elenco, que o autor aprova) e o vídeo (o quadro animado no fal.ai,
 * em segundo plano). O vídeo só sai de quadro aprovado: a imagem custa centavos, o vídeo custa reais.
 */
@Slf4j
@Service
public class NovelaStudio {

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaScripts scripts;
    private final Storyboards storyboards;
    private final Universes universes;
    private final Manuscripts manuscripts;
    private final VideoModel video;
    private final Clock clock;
    private final TransactionTemplate tx;

    NovelaStudio(JdbcClient jdbc, NovelaService novelas, NovelaScripts scripts, Storyboards storyboards,
                 Universes universes, Manuscripts manuscripts, VideoModel video, Clock clock,
                 PlatformTransactionManager transactions) {
        this.tx = new TransactionTemplate(transactions);
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.scripts = scripts;
        this.storyboards = storyboards;
        this.universes = universes;
        this.manuscripts = manuscripts;
        this.video = video;
        this.clock = clock;
    }

    /**
     * @param frameUrl  o quadro atual (null se não gerado)
     * @param videoUrl  o vídeo pronto (null enquanto não)
     * @param videoState null, queued, ready, failed ou moderated
     */
    public record Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                        UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                        String videoError) {
    }

    public record Episode(UUID id, int number, String title, String synopsis, boolean approved, List<Scene> scenes) {
    }

    /** {@code videoEnabled}: o servidor tem o gerador de vídeo ligado. */
    public record Script(List<Episode> episodes, boolean videoEnabled, int sceneSeconds) {
    }

    @Transactional(readOnly = true)
    public Script script(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        return new Script(novelaId == null ? List.of() : episodes(novelaId, universeOf(ownerId, bookId)),
                !"off".equals(video.provider()), video.seconds());
    }

    /**
     * Escreve (ou reescreve) o roteiro com a IA. Precisa do estilo e de pelo menos um personagem com a folha aprovada:
     * só o elenco aprovado entra em cena. Reescrever apaga o roteiro anterior (quadros e vídeos ficam na galeria).
     */
    public Script writeScript(UUID ownerId, UUID bookId, int episodes) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        if (novela.style() == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        List<NovelaService.CastMember> approved = novela.cast().stream().filter(NovelaService.CastMember::approved).toList();
        if (approved.isEmpty()) {
            throw ApiException.unprocessable("novela_cast_required",
                    "Aprove a folha de referência de pelo menos um personagem antes do roteiro.");
        }
        Map<UUID, String> ages = ages(bookId, ownerId);
        List<NovelaScripts.CastMember> cast = approved.stream()
                .map(m -> new NovelaScripts.CastMember(m.characterId(), m.name(), ages.get(m.characterId()))).toList();
        List<NovelaScripts.Episode> written = scripts.write(ownerId, bookId, novela.style(), cast, episodes);
        UUID novelaId = novelaId(bookId);
        tx.executeWithoutResult(status -> saveScript(novelaId, written));
        log.info("Roteiro da novela do livro {}: {} episódios", bookId, written.size());
        return script(ownerId, bookId);
    }

    private void saveScript(UUID novelaId, List<NovelaScripts.Episode> written) {
        Timestamp now = now();
        jdbc.sql("delete from novela.episodes where novela_id = :novela").param("novela", novelaId).update();
        int number = 1;
        for (NovelaScripts.Episode episode : written) {
            UUID episodeId = UUID.randomUUID();
            jdbc.sql("""
                            insert into novela.episodes (id, novela_id, number, title, synopsis, created_at, updated_at)
                            values (:id, :novela, :number, :title, :synopsis, :now, :now)
                            """)
                    .param("id", episodeId).param("novela", novelaId).param("number", number++)
                    .param("title", episode.title().isBlank() ? "Episódio " + (number - 1) : episode.title())
                    .param("synopsis", episode.synopsis()).param("now", now).update();
            int position = 1;
            for (NovelaScripts.Scene scene : episode.scenes()) {
                jdbc.sql("""
                                insert into novela.scenes (id, episode_id, position, description, narration, character_ids,
                                                           updated_at)
                                values (:id, :episode, :position, :description, :narration, :characters, :now)
                                """)
                        .param("id", UUID.randomUUID()).param("episode", episodeId).param("position", position++)
                        .param("description", scene.description()).param("narration", scene.narration())
                        .param("characters", scene.characterIds().toArray(new UUID[0])).param("now", now).update();
            }
        }
    }

    /** O autor reescreve a cena. Mudar a descrição ou quem aparece desaprova o quadro (ele não mostra mais a cena). */
    @Transactional
    public Scene editScene(UUID ownerId, UUID bookId, UUID sceneId, String description, String narration,
                           List<UUID> characterIds) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene current = scene(ownerId, bookId, sceneId);
        String text = description == null ? "" : description.strip();
        if (text.isEmpty() || text.length() > 400) {
            throw ApiException.unprocessable("novela_scene_invalid", "Descreva a cena em até 400 caracteres.");
        }
        String line = narration == null ? "" : narration.strip();
        if (line.length() > 160) {
            throw ApiException.unprocessable("novela_scene_invalid", "A narração passa de 160 caracteres.");
        }
        List<UUID> cast = novela.cast().stream().map(NovelaService.CastMember::characterId).toList();
        List<UUID> who = characterIds == null ? List.of() : characterIds.stream().distinct().filter(cast::contains).limit(4).toList();
        boolean changed = !text.equals(current.description()) || !who.equals(current.characterIds());
        jdbc.sql("""
                        update novela.scenes set description = :description, narration = :narration,
                               character_ids = :characters, updated_at = :now,
                               frame_approved_at = case when :changed then null else frame_approved_at end
                         where id = :id
                        """)
                .param("description", text).param("narration", line).param("characters", who.toArray(new UUID[0]))
                .param("changed", changed).param("now", now()).param("id", sceneId).update();
        return scene(ownerId, bookId, sceneId);
    }

    /** O quadro da cena (conta como ilustração). Gerar de novo volta a esperar a aprovação. */
    public Scene frame(UUID ownerId, UUID bookId, UUID sceneId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        Map<UUID, NovelaService.CastMember> cast = new LinkedHashMap<>();
        novela.cast().forEach(m -> cast.put(m.characterId(), m));
        List<UUID> sheets = scene.characterIds().stream().map(cast::get)
                .filter(m -> m != null && m.approved() && m.sheetImageId() != null)
                .map(NovelaService.CastMember::sheetImageId).toList();
        UUID universeId = universeOf(ownerId, bookId);
        Storyboards.Frame frame = storyboards.frame(ownerId, universeId, scene.characterIds(), sheets,
                scene.description(), novela.style());
        jdbc.sql("update novela.scenes set frame_image_id = :image, frame_approved_at = null, updated_at = :now where id = :id")
                .param("image", frame.imageId()).param("now", now()).param("id", sceneId).update();
        return scene(ownerId, bookId, sceneId);
    }

    @Transactional
    public Scene approveFrame(UUID ownerId, UUID bookId, UUID sceneId, boolean approved) {
        novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        if (scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro da cena antes de aprovar.");
        }
        jdbc.sql("update novela.scenes set frame_approved_at = :at, updated_at = :now where id = :id")
                .param("at", approved ? now() : null).param("now", now()).param("id", sceneId).update();
        return scene(ownerId, bookId, sceneId);
    }

    /** Manda o quadro aprovado para virar vídeo; o {@link VideoJobs} acompanha até ficar pronto. */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId) {
        novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        if (!scene.frameApproved()) {
            throw ApiException.unprocessable("novela_frame_not_approved",
                    "Aprove o quadro da cena antes do vídeo: é dele que o vídeo sai.");
        }
        if ("queued".equals(scene.videoState())) {
            throw ApiException.conflict("novela_video_running", "O vídeo desta cena já está sendo feito.", Map.of());
        }
        UUID universeId = universeOf(ownerId, bookId);
        String image = universes.imageReference(universeId, scene.frameImageId())
                .map(ref -> ref.startsWith("https://") ? ref : "data:image/jpeg;base64," + ref)
                .orElseThrow(() -> ApiException.unprocessable("novela_frame_missing", "O quadro não está mais na galeria."));
        VideoModel.Job job = video.submit(motionPrompt(scene), image);
        jdbc.sql("""
                        update novela.scenes set video_status = 'queued', video_status_url = :status,
                               video_response_url = :response, video_error = null, video_requested_at = :now,
                               video_seconds = :seconds, updated_at = :now
                         where id = :id
                        """)
                .param("status", job.statusUrl()).param("response", job.responseUrl()).param("now", now())
                .param("seconds", video.seconds()).param("id", sceneId).update();
        log.info("Vídeo pedido para a cena {} ({}, {} s)", sceneId, video.model(), video.seconds());
        return scene(ownerId, bookId, sceneId);
    }

    /** O movimento da cena: a descrição do autor e um pedido de câmera calma, sem texto na tela. */
    static String motionPrompt(Scene scene) {
        return scene.description() + " Smooth natural motion, subtle camera movement, consistent characters, "
                + "cinematic lighting, no text on screen.";
    }

    // ===== leitura =====

    private List<Episode> episodes(UUID novelaId, UUID universeId) {
        Map<UUID, String> sheetUrls = new LinkedHashMap<>();
        List<Episode> episodes = new ArrayList<>();
        List<Object[]> rows = jdbc.sql("""
                        select id, number, title, synopsis, approved_at from novela.episodes
                         where novela_id = :novela order by number
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> new Object[]{rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("title"), rs.getString("synopsis"), rs.getTimestamp("approved_at")})
                .list();
        for (Object[] row : rows) {
            UUID id = (UUID) row[0];
            List<Scene> scenes = jdbc.sql(SCENE_SELECT + " where s.episode_id = :episode order by s.position")
                    .param("episode", id).query((rs, i) -> sceneOf(rs, universeId, sheetUrls)).list();
            episodes.add(new Episode(id, (int) row[1], (String) row[2], (String) row[3], row[4] != null, scenes));
        }
        return episodes;
    }

    private static final String SCENE_SELECT = """
            select s.id, s.position, s.description, s.narration, s.character_ids, s.frame_image_id, s.frame_approved_at,
                   s.video_status, s.video_url, s.video_error
              from novela.scenes s""";

    private Scene sceneOf(ResultSet rs, UUID universeId, Map<UUID, String> cache) throws SQLException {
        UUID frame = rs.getObject("frame_image_id", UUID.class);
        String frameUrl = frame == null || universeId == null ? null
                : cache.computeIfAbsent(frame, f -> universes.imageUrl(universeId, f).orElse(null));
        return new Scene(rs.getObject("id", UUID.class), rs.getInt("position"), rs.getString("description"),
                rs.getString("narration"), uuids(rs.getArray("character_ids")), frameUrl == null ? null : frame,
                frameUrl, frameUrl != null && rs.getTimestamp("frame_approved_at") != null,
                rs.getString("video_status"), rs.getString("video_url"), rs.getString("video_error"));
    }

    private static List<UUID> uuids(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object[] values = (Object[]) array.getArray();
        return Arrays.stream(values).map(v -> v instanceof UUID u ? u : UUID.fromString(v.toString())).toList();
    }

    private Scene scene(UUID ownerId, UUID bookId, UUID sceneId) {
        UUID novelaId = novelaId(bookId);
        UUID universeId = universeOf(ownerId, bookId);
        return jdbc.sql(SCENE_SELECT + """
                         join novela.episodes e on e.id = s.episode_id
                        where s.id = :id and e.novela_id = :novela
                        """)
                .param("id", sceneId).param("novela", novelaId)
                .query((rs, i) -> sceneOf(rs, universeId, new LinkedHashMap<>())).optional()
                .orElseThrow(() -> ApiException.notFound("novela_scene_not_found", "Cena não encontrada."));
    }

    private UUID universeOf(UUID ownerId, UUID bookId) {
        return manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::universeId).orElse(null);
    }

    private UUID novelaId(UUID bookId) {
        return jdbc.sql("select id from novela.novelas where book_id = :book").param("book", bookId)
                .query(UUID.class).optional().orElse(null);
    }

    private Map<UUID, String> ages(UUID bookId, UUID ownerId) {
        Map<UUID, String> ages = new LinkedHashMap<>();
        manuscripts.bookBrief(ownerId, bookId).ifPresent(book -> universes.entities(book.universeId()).forEach(e -> {
            var age = e.appearance().get("apparentAge");
            if (age != null) {
                ages.put(e.id(), age.label());
            }
        }));
        return ages;
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
