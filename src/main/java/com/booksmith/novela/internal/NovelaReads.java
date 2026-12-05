package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.novela.internal.NovelaModel.Episode;
import com.booksmith.novela.internal.NovelaModel.Film;
import com.booksmith.novela.internal.NovelaModel.Moment;
import com.booksmith.novela.internal.NovelaModel.Scene;
import com.booksmith.novela.internal.NovelaModel.Script;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.novela.internal.video.VideoProviders;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A leitura da novela no banco: o roteiro inteiro como a tela mostra, e as buscas que as outras partes usam. */
@Component
@RequiredArgsConstructor
public class NovelaReads {

    /** Montagem sem resposta depois disso (a API reiniciou no meio) aparece como falha. */
    static final Duration FILM_GIVE_UP = Duration.ofMinutes(10);

    private static final String FILM_SELECT = """
            select id, title, scene_ids, status, url, error, seconds, created_at, updated_at from novela.films""";
    private static final String SCENE_SELECT = """
            select s.id, s.position, s.description, s.narration, s.character_ids, s.frame_image_id, s.frame_approved_at,
                   s.video_status, s.video_url, s.video_error, s.frame_reference, s.speaker_id, s.voice, s.lines,
                   s.world_ids, s.camera_shot, s.camera_move, s.lighting, s.seconds
              from novela.scenes s""";

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final Universes universes;
    private final Manuscripts manuscripts;
    private final VideoModel video;
    private final VideoProviders providers;
    private final VideoKeys keys;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${booksmith.novela.video.usd-per-second:0.48}")
    private double usdPerSecond;
    /** O saldo pré-pago (null nos testes de unidade = desligado). */
    private com.booksmith.billing.api.Wallet wallet;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWallet(com.booksmith.billing.api.Wallet wallet) {
        this.wallet = wallet;
    }

    /** O roteiro como a tela mostra: episódios com as cenas, filmes, momentos e o estado do gerador de vídeo. */
    @Transactional(readOnly = true)
    public Script script(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        String credit = "missing";
        boolean paused = false;
        if (!"off".equals(video.provider())) {
            try {
                String key = keys.keyFor(ownerId).orElse(null);
                credit = key != null ? "own" : keys.paysWithWallet(ownerId) ? "wallet" : "house";
                paused = video.outOfCredit(key);
            } catch (ApiException e) {
                credit = "missing";
            }
        }
        boolean paysWallet = "wallet".equals(credit) && wallet != null;
        long falCents = paysWallet ? wallet.videoCentsPerSecond(VideoProviders.FAL) : 0;
        long higgsfieldCents = paysWallet ? wallet.videoCentsPerSecond(VideoProviders.HIGGSFIELD) : 0;
        return new Script(novelaId == null ? List.of() : episodes(novelaId, universeOf(ownerId, bookId)),
                novelaId == null ? List.of() : films(novelaId), novelaId == null ? List.of() : moments(novelaId),
                !"off".equals(video.provider()), video.seconds(), paused, credit, usdPerSecond,
                providers.hasHiggsfield() && (keys.house(ownerId) || higgsfieldCents > 0),
                providers.usdPerSecond(VideoProviders.HIGGSFIELD),
                paysWallet ? wallet.balance(ownerId) : 0, falCents, higgsfieldCents,
                paysWallet ? wallet.videoCentsPerSecond(VideoProviders.FAL, SceneVideos.DRAFT_RESOLUTION) : 0,
                paysWallet ? wallet.videoCentsPerSecond(VideoProviders.HIGGSFIELD, SceneVideos.DRAFT_RESOLUTION) : 0);
    }

    UUID novelaId(UUID bookId) {
        return jdbc.sql("select id from novela.novelas where book_id = :book").param("book", bookId)
                .query(UUID.class).optional().orElse(null);
    }

    UUID universeOf(UUID ownerId, UUID bookId) {
        return manuscripts.bookBrief(ownerId, bookId).map(Manuscripts.BookBrief::universeId).orElse(null);
    }

    /** As fichas do universo do livro, pelo id (idade, aparência e apelidos de cada personagem). */
    Map<UUID, Universes.KnownEntity> known(UUID bookId, UUID ownerId) {
        Map<UUID, Universes.KnownEntity> known = new LinkedHashMap<>();
        manuscripts.bookBrief(ownerId, bookId)
                .ifPresent(book -> universes.entities(book.universeId()).forEach(e -> known.put(e.id(), e)));
        return known;
    }

    Scene scene(UUID ownerId, UUID bookId, UUID sceneId) {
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

    List<Moment> moments(UUID novelaId) {
        return jdbc.sql("""
                        select m.id, m.chapter_id, m.chapter_position, m.chapter_title, m.position, m.title, m.summary,
                               m.excerpt, m.character_ids,
                               exists(select 1 from novela.episodes e where e.moment_id = m.id) as used
                          from novela.moments m
                         where m.novela_id = :novela
                         order by m.chapter_position nulls first, m.position
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> new Moment(rs.getObject("id", UUID.class), rs.getObject("chapter_id", UUID.class),
                        (Integer) rs.getObject("chapter_position"), rs.getString("chapter_title"), rs.getInt("position"),
                        rs.getString("title"), rs.getString("summary"), rs.getString("excerpt"),
                        uuids(rs.getArray("character_ids")), rs.getBoolean("used")))
                .list();
    }

    void requireEpisode(UUID novelaId, UUID episodeId) {
        Boolean found = jdbc.sql("""
                        select exists(select 1 from novela.episodes where id = :id and novela_id = :novela)
                        """)
                .param("id", episodeId).param("novela", novelaId).query(Boolean.class).single();
        if (novelaId == null || !Boolean.TRUE.equals(found)) {
            throw ApiException.notFound("novela_episode_not_found", "Episódio não encontrado.");
        }
    }

    UUID episodeOf(UUID novelaId, UUID sceneId) {
        return jdbc.sql("""
                        select s.episode_id from novela.scenes s join novela.episodes e on e.id = s.episode_id
                         where s.id = :id and e.novela_id = :novela
                        """)
                .param("id", sceneId).param("novela", novelaId).query(UUID.class).optional()
                .orElseThrow(() -> ApiException.notFound("novela_scene_not_found", "Cena não encontrada."));
    }

    List<UUID> episodeIds(UUID novelaId) {
        return jdbc.sql("select id from novela.episodes where novela_id = :novela order by number")
                .param("novela", novelaId).query(UUID.class).list();
    }

    List<UUID> sceneIds(UUID episodeId) {
        return jdbc.sql("select id from novela.scenes where episode_id = :episode order by position")
                .param("episode", episodeId).query(UUID.class).list();
    }

    Film film(UUID novelaId, UUID filmId) {
        return jdbc.sql(FILM_SELECT + " where novela_id = :novela and id = :id")
                .param("novela", novelaId).param("id", filmId).query((rs, i) -> filmOf(rs)).optional().orElse(null);
    }

    private List<Film> films(UUID novelaId) {
        return jdbc.sql(FILM_SELECT + " where novela_id = :novela order by created_at desc limit 30")
                .param("novela", novelaId).query((rs, i) -> filmOf(rs)).list();
    }

    private Film filmOf(ResultSet rs) throws SQLException {
        String status = rs.getString("status");
        String error = rs.getString("error");
        // Montagem que ficou sem resposta (a API reiniciou no meio): falhou
        if ("rendering".equals(status)
                && rs.getTimestamp("updated_at").toInstant().plus(FILM_GIVE_UP).isBefore(Instant.now(clock))) {
            status = "failed";
            error = "A montagem foi interrompida. Tente de novo.";
        }
        BigDecimal seconds = rs.getBigDecimal("seconds");
        return new Film(rs.getObject("id", UUID.class), rs.getString("title"), uuids(rs.getArray("scene_ids")), status,
                rs.getString("url"), error, seconds == null ? null : seconds.doubleValue(),
                rs.getTimestamp("created_at").toInstant());
    }

    private List<Episode> episodes(UUID novelaId, UUID universeId) {
        Map<UUID, String> sheetUrls = new LinkedHashMap<>();
        List<Episode> episodes = new ArrayList<>();
        List<Object[]> rows = jdbc.sql("""
                        select id, number, title, synopsis, approved_at, chapter_id, chapter_title, film_wanted_at, screenplay
                          from novela.episodes
                         where novela_id = :novela order by number
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> new Object[]{rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("title"), rs.getString("synopsis"), rs.getTimestamp("approved_at"),
                        rs.getObject("chapter_id", UUID.class), rs.getString("chapter_title"),
                        rs.getTimestamp("film_wanted_at"), rs.getString("screenplay")})
                .list();
        for (Object[] row : rows) {
            UUID id = (UUID) row[0];
            List<Scene> scenes = jdbc.sql(SCENE_SELECT + " where s.episode_id = :episode order by s.position")
                    .param("episode", id).query((rs, i) -> sceneOf(rs, universeId, sheetUrls)).list();
            episodes.add(new Episode(id, (int) row[1], (String) row[2], (String) row[3], row[4] != null,
                    (UUID) row[5], (String) row[6], scenes, row[7] != null, (String) row[8]));
        }
        return episodes;
    }

    private Scene sceneOf(ResultSet rs, UUID universeId, Map<UUID, String> cache) throws SQLException {
        UUID frame = rs.getObject("frame_image_id", UUID.class);
        String frameUrl = frame == null || universeId == null ? null
                : cache.computeIfAbsent(frame, f -> universes.imageUrl(universeId, f).orElse(null));
        return new Scene(rs.getObject("id", UUID.class), rs.getInt("position"), rs.getString("description"),
                rs.getString("narration"), uuids(rs.getArray("character_ids")), frameUrl == null ? null : frame,
                frameUrl, frameUrl != null && rs.getTimestamp("frame_approved_at") != null,
                rs.getString("video_status"), rs.getString("video_url"), rs.getString("video_error"),
                rs.getString("frame_reference"), rs.getObject("speaker_id", UUID.class), rs.getString("voice"),
                SceneLines.parse(rs.getString("lines")), uuids(rs.getArray("world_ids")),
                rs.getString("camera_shot"), rs.getString("camera_move"), rs.getString("lighting"),
                rs.getObject("seconds", Integer.class));
    }

    private static List<UUID> uuids(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object[] values = (Object[]) array.getArray();
        return Arrays.stream(values).map(v -> v instanceof UUID u ? u : UUID.fromString(v.toString())).toList();
    }
}
