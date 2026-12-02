package com.booksmith.novela.internal;

import com.booksmith.assist.api.NovelaScripts;
import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.i18n.AppLocale;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.media.api.VideoStorage;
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
    private final VideoStorage videos;
    private final VideoKeys keys;
    private final Clock clock;
    private final TransactionTemplate tx;

    NovelaStudio(JdbcClient jdbc, NovelaService novelas, NovelaScripts scripts, Storyboards storyboards,
                 Universes universes, Manuscripts manuscripts, VideoModel video, VideoStorage videos, VideoKeys keys,
                 Clock clock, PlatformTransactionManager transactions) {
        this.videos = videos;
        this.keys = keys;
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
     * @param frameReference de onde o quadro tira a cara dos personagens: {@code sheets} (folhas) ou {@code portraits}
     * @param speakerId      quem diz a narração em voz no vídeo (do elenco); null = o narrador, em off
     * @param voice          o tipo de voz (ex.: "voz de menina de 8 anos"); pode ser vazio
     * @param lines          as falas em ordem (quem diz, o texto e a voz); a narração é a legenda, as falas juntas
     */
    public record Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                        UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                        String videoError, String frameReference, UUID speakerId, String voice, List<Line> lines) {

        public Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                     UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                     String videoError, String frameReference, UUID speakerId, String voice) {
            this(id, position, description, narration, characterIds, frameImageId, frameUrl, frameApproved, videoState,
                    videoUrl, videoError, frameReference, speakerId, voice, List.of());
        }
    }

    /**
     * Uma fala da cena.
     *
     * @param speakerId quem diz (do elenco, presente na cena); null = o narrador, em off
     * @param voice     como é a voz (ex.: "voz doce de menina de 8 anos"); pode ser vazio
     */
    public record Line(UUID speakerId, String text, String voice) {
    }

    /** O máximo de falas numa cena (5 segundos não cabem mais que isso). */
    public static final int MAX_LINES = 6;
    static final int MAX_LINE = 160;
    static final int MAX_CAPTION = 300;
    private static final tools.jackson.databind.json.JsonMapper JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();

    /** {@code chapterId}/{@code chapterTitle}: o capítulo de onde o episódio veio (null = roteiro do livro inteiro). */
    public record Episode(UUID id, int number, String title, String synopsis, boolean approved, UUID chapterId,
                          String chapterTitle, List<Scene> scenes) {
    }

    /**
     * Um filme montado com as cenas prontas que o autor escolheu.
     *
     * @param status rendering, ready ou failed
     */
    public record Film(UUID id, String title, List<UUID> sceneIds, String status, String url, String error,
                       Double seconds, Instant createdAt) {
    }

    /**
     * {@code videoEnabled}: o servidor tem o gerador de vídeo ligado; {@code videoPaused}: ligado, mas sem crédito na
     * conta usada (os botões de vídeo ficam desligados até recarregar); {@code videoCredit}: de onde sai o crédito
     * ({@code own}, {@code house} ou {@code missing}, que pede a chave).
     */
    public record Script(List<Episode> episodes, List<Film> films, List<Moment> moments, boolean videoEnabled,
                         int sceneSeconds, boolean videoPaused, String videoCredit) {
    }

    /** O máximo de cenas num filme (um minuto com cenas de 5 segundos). */
    public static final int MAX_FILM_SCENES = 12;
    /** Montagem sem resposta depois disso (a API reiniciou no meio) aparece como falha. */
    static final java.time.Duration FILM_GIVE_UP = java.time.Duration.ofMinutes(10);

    @Transactional(readOnly = true)
    public Script script(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        String credit = "missing";
        boolean paused = false;
        if (!"off".equals(video.provider())) {
            try {
                String key = keys.keyFor(ownerId).orElse(null);
                credit = key == null ? "house" : "own";
                paused = video.outOfCredit(key);
            } catch (ApiException e) {
                credit = "missing";
            }
        }
        return new Script(novelaId == null ? List.of() : episodes(novelaId, universeOf(ownerId, bookId)),
                novelaId == null ? List.of() : films(novelaId), novelaId == null ? List.of() : moments(novelaId),
                !"off".equals(video.provider()), video.seconds(), paused, credit);
    }

    /**
     * Escreve (ou reescreve) o roteiro com a IA. Precisa do estilo e de pelo menos um personagem com a folha aprovada:
     * só o elenco aprovado entra em cena. Do livro inteiro, reescrever apaga o roteiro anterior; de um capítulo, troca
     * só os episódios daquele capítulo e mantém o resto, na ordem do livro (quadros e vídeos ficam na galeria).
     *
     * @param chapterId null = o livro inteiro
     */
    public Script writeScript(UUID ownerId, UUID bookId, int episodes, UUID chapterId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        List<NovelaScripts.CastMember> cast = scriptCast(ownerId, bookId, novela);
        List<NovelaScripts.Episode> written = scripts.write(ownerId, bookId, novela.style(), cast, episodes, chapterId);
        Chapter chapter = chapterId == null ? null : chapter(ownerId, bookId, chapterId);
        UUID novelaId = novelaId(bookId);
        tx.executeWithoutResult(status -> {
            if (chapter == null) {
                jdbc.sql("delete from novela.episodes where novela_id = :novela").param("novela", novelaId).update();
            } else {
                jdbc.sql("delete from novela.episodes where novela_id = :novela and chapter_id = :chapter")
                        .param("novela", novelaId).param("chapter", chapter.id()).update();
            }
            insertEpisodes(novelaId, written, written.stream().map(e -> new Source(chapter, null, null)).toList());
        });
        log.info("Roteiro da novela do livro {}{}: {} episódios", bookId, chapter == null ? "" : " (um capítulo)",
                written.size());
        return script(ownerId, bookId);
    }

    /**
     * Um episódio por momento escolhido (na ordem dos momentos no livro). Escrever de novo um momento troca só o
     * episódio dele; os outros ficam.
     */
    public Script writeFromMoments(UUID ownerId, UUID bookId, List<UUID> momentIds) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        List<NovelaScripts.CastMember> cast = scriptCast(ownerId, bookId, novela);
        UUID novelaId = novelaId(bookId);
        List<UUID> ids = momentIds == null ? List.of() : momentIds.stream().distinct().toList();
        if (novelaId == null || ids.isEmpty() || ids.size() > NovelaScripts.MAX_EPISODES) {
            throw ApiException.unprocessable("novela_script_invalid",
                    "Escolha de 1 a %d momentos.".formatted(NovelaScripts.MAX_EPISODES)).withMessageKey("novela_script_invalid.3").withArgs(NovelaScripts.MAX_EPISODES);
        }
        List<Moment> chosen = moments(novelaId).stream().filter(m -> ids.contains(m.id())).toList();
        if (chosen.size() != ids.size()) {
            throw ApiException.unprocessable("novela_moment_not_found",
                    "Um dos momentos escolhidos não existe mais. Separe os momentos de novo.");
        }
        List<NovelaScripts.Moment> input = chosen.stream().map(m -> new NovelaScripts.Moment(m.chapterId(),
                m.chapterPosition() == null ? 0 : m.chapterPosition(), m.chapterTitle(), m.title(), m.summary(),
                m.excerpt(), m.characterIds())).toList();
        List<NovelaScripts.Episode> written = scripts.writeFromMoments(ownerId, bookId, novela.style(), cast, input);
        List<Source> sources = new ArrayList<>();
        for (int i = 0; i < written.size(); i++) {
            Moment m = chosen.get(i);
            Chapter chapter = m.chapterId() == null ? null
                    : new Chapter(m.chapterId(), m.chapterPosition() == null ? 0 : m.chapterPosition(), m.chapterTitle());
            sources.add(new Source(chapter, m.id(), m.position()));
        }
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from novela.episodes where novela_id = :novela and moment_id = any(:ids)")
                    .param("novela", novelaId).param("ids", ids.toArray(new UUID[0])).update();
            insertEpisodes(novelaId, written, sources);
        });
        log.info("Roteiro da novela do livro {} a partir de {} momentos", bookId, written.size());
        return script(ownerId, bookId);
    }

    /** O elenco aprovado (com a idade aparente), exigindo o estilo e pelo menos um aprovado. */
    private List<NovelaScripts.CastMember> scriptCast(UUID ownerId, UUID bookId, NovelaService.Novela novela) {
        if (novela.style() == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        List<NovelaService.CastMember> approved = novela.cast().stream().filter(NovelaService.CastMember::approved).toList();
        if (approved.isEmpty()) {
            throw ApiException.unprocessable("novela_cast_required",
                    "Aprove a folha de referência de pelo menos um personagem antes do roteiro.");
        }
        Map<UUID, Universes.KnownEntity> known = known(bookId, ownerId);
        return approved.stream().map(m -> castMember(m, known)).toList();
    }

    record Chapter(UUID id, int position, String title) {
    }

    /** De onde o episódio veio: o capítulo (null = livro inteiro) e o momento (null = sem momento). */
    record Source(Chapter chapter, UUID momentId, Integer momentPosition) {
    }

    private Chapter chapter(UUID ownerId, UUID bookId, UUID chapterId) {
        return manuscripts.bookText(ownerId, bookId).chapters().stream().filter(c -> c.chapterId().equals(chapterId))
                .findFirst().map(c -> new Chapter(c.chapterId(), c.position(), c.title()))
                .orElseThrow(() -> ApiException.notFound("chapter_not_found", "Capítulo não encontrado."));
    }

    private void insertEpisodes(UUID novelaId, List<NovelaScripts.Episode> written, List<Source> sources) {
        Timestamp now = now();
        // Números provisórios, longe dos que existem; no fim todos são renumerados na ordem do livro
        int number = 100_001;
        for (int i = 0; i < written.size(); i++) {
            NovelaScripts.Episode episode = written.get(i);
            Source source = sources.get(i);
            Chapter chapter = source.chapter();
            UUID episodeId = UUID.randomUUID();
            jdbc.sql("""
                            insert into novela.episodes (id, novela_id, number, title, synopsis, chapter_id,
                                                         chapter_position, chapter_title, moment_id, moment_position,
                                                         created_at, updated_at)
                            values (:id, :novela, :number, :title, :synopsis, :chapter, :position, :chapterTitle,
                                    :moment, :momentPosition, :now, :now)
                            """)
                    .param("id", episodeId).param("novela", novelaId).param("number", number++)
                    .param("chapter", chapter == null ? null : chapter.id())
                    .param("position", chapter == null ? null : chapter.position())
                    .param("chapterTitle", chapter == null ? null : chapter.title())
                    .param("moment", source.momentId()).param("momentPosition", source.momentPosition())
                    .param("title", episode.title().isBlank() ? "Episódio" : episode.title())
                    .param("synopsis", episode.synopsis()).param("now", now).update();
            int position = 1;
            for (NovelaScripts.Scene scene : episode.scenes()) {
                jdbc.sql("""
                                insert into novela.scenes (id, episode_id, position, description, narration, character_ids,
                                                           speaker_id, voice, lines, updated_at)
                                values (:id, :episode, :position, :description, :narration, :characters, :speaker,
                                        :voice, cast(:lines as jsonb), :now)
                                """)
                        .param("id", UUID.randomUUID()).param("episode", episodeId).param("position", position++)
                        .param("description", scene.description()).param("narration", scene.narration())
                        .param("speaker", scene.speakerId()).param("voice", blankToNull(scene.voice()))
                        .param("lines", json(scene.narration() == null || scene.narration().isBlank() ? List.of()
                                : List.of(new Line(scene.speakerId(), scene.narration(), blankToNull(scene.voice())))))
                        .param("characters", scene.characterIds().toArray(new UUID[0])).param("now", now).update();
            }
        }
        renumber(novelaId);
    }

    /**
     * 1, 2, 3… na ordem do livro: o roteiro do livro inteiro primeiro, depois os capítulos pela posição e, dentro do
     * capítulo, pela ordem dos momentos.
     */
    private void renumber(UUID novelaId) {
        jdbc.sql("update novela.episodes set number = -number where novela_id = :novela").param("novela", novelaId)
                .update();
        jdbc.sql("""
                        update novela.episodes e set number = r.n
                          from (select id, row_number() over (order by chapter_position nulls first,
                                                                       moment_position nulls first, number desc) as n
                                  from novela.episodes where novela_id = :novela) r
                         where e.id = r.id
                        """)
                .param("novela", novelaId).update();
    }

    // ===== momentos =====

    /**
     * Um momento do livro que a IA separou; {@code used}: já tem episódio escrito a partir dele.
     */
    public record Moment(UUID id, UUID chapterId, Integer chapterPosition, String chapterTitle, int position,
                         String title, String summary, String excerpt, List<UUID> characterIds, boolean used) {
    }

    /**
     * A IA separa os momentos do livro (ou do capítulo) que rendem cena. Separar de novo troca os momentos daquele
     * capítulo (ou todos, no livro inteiro); episódios já escritos ficam. Gasta um uso de IA.
     */
    public Script findMoments(UUID ownerId, UUID bookId, UUID chapterId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Map<UUID, Universes.KnownEntity> known = known(bookId, ownerId);
        List<NovelaScripts.CastMember> cast = novela.cast().stream().map(m -> castMember(m, known)).toList();
        List<NovelaScripts.Moment> found = scripts.moments(ownerId, bookId, cast, chapterId);
        UUID novelaId = novelaId(bookId);
        if (novelaId == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        tx.executeWithoutResult(status -> {
            if (chapterId == null) {
                jdbc.sql("delete from novela.moments where novela_id = :novela").param("novela", novelaId).update();
            } else {
                jdbc.sql("delete from novela.moments where novela_id = :novela and chapter_id = :chapter")
                        .param("novela", novelaId).param("chapter", chapterId).update();
            }
            int position = 1;
            for (NovelaScripts.Moment m : found) {
                jdbc.sql("""
                                insert into novela.moments (id, novela_id, chapter_id, chapter_position, chapter_title,
                                                            position, title, summary, excerpt, character_ids, created_at)
                                values (:id, :novela, :chapter, :chapterPosition, :chapterTitle, :position, :title,
                                        :summary, :excerpt, :characters, :now)
                                """)
                        .param("id", UUID.randomUUID()).param("novela", novelaId).param("chapter", m.chapterId())
                        .param("chapterPosition", m.chapterPosition()).param("chapterTitle", m.chapterTitle())
                        .param("position", position++).param("title", m.title()).param("summary", m.summary())
                        .param("excerpt", m.excerpt()).param("characters", m.characterIds().toArray(new UUID[0]))
                        .param("now", now()).update();
            }
        });
        log.info("Momentos da novela do livro {}{}: {}", bookId, chapterId == null ? "" : " (um capítulo)", found.size());
        return script(ownerId, bookId);
    }

    private List<Moment> moments(UUID novelaId) {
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

    /** O autor reescreve a cena. Mudar a descrição ou quem aparece desaprova o quadro (ele não mostra mais a cena). */
    @Transactional
    public Scene editScene(UUID ownerId, UUID bookId, UUID sceneId, String description, String narration,
                           List<UUID> characterIds) {
        Scene current = scene(ownerId, bookId, sceneId);
        return editScene(ownerId, bookId, sceneId, description, narration, characterIds, current.speakerId(),
                current.voice());
    }

    /**
     * @param speakerId quem diz a narração (precisa estar entre os que aparecem); null = o narrador
     * @param voice     o tipo de voz, até 80 caracteres
     */
    @Transactional
    public Scene editScene(UUID ownerId, UUID bookId, UUID sceneId, String description, String narration,
                           List<UUID> characterIds, UUID speakerId, String voice) {
        String line = narration == null ? "" : narration.strip();
        if (line.length() > MAX_LINE) {
            throw ApiException.unprocessable("novela_scene_invalid", "A narração passa de 160 caracteres.").withMessageKey("novela_scene_invalid.1");
        }
        return editScene(ownerId, bookId, sceneId, description, characterIds,
                line.isEmpty() ? List.of() : List.of(new Line(speakerId, line, voice)));
    }

    /**
     * O autor reescreve a cena com as falas em ordem. Mudar a descrição ou quem aparece desaprova o quadro; as falas
     * não (o quadro não mostra o que é dito).
     */
    @Transactional
    public Scene editScene(UUID ownerId, UUID bookId, UUID sceneId, String description, List<UUID> characterIds,
                           List<Line> lines) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene current = scene(ownerId, bookId, sceneId);
        String text = sceneText(description);
        List<UUID> who = who(novela, characterIds);
        List<Line> said = cleanLines(lines, who);
        boolean changed = !text.equals(current.description()) || !who.equals(current.characterIds());
        Line first = said.isEmpty() ? null : said.getFirst();
        jdbc.sql("""
                        update novela.scenes set description = :description, narration = :narration,
                               character_ids = :characters, speaker_id = :speaker, voice = :voice,
                               lines = cast(:lines as jsonb), updated_at = :now,
                               frame_approved_at = case when :changed then null else frame_approved_at end
                         where id = :id
                        """)
                .param("description", text).param("narration", caption(said))
                .param("characters", who.toArray(new UUID[0])).param("speaker", first == null ? null : first.speakerId())
                .param("voice", first == null ? null : first.voice()).param("lines", json(said))
                .param("changed", changed).param("now", now()).param("id", sceneId).update();
        return scene(ownerId, bookId, sceneId);
    }

    /** Uma cena escrita à mão, no fim do episódio. */
    public Script addScene(UUID ownerId, UUID bookId, UUID episodeId, String description, List<UUID> characterIds,
                           List<Line> lines) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        String text = sceneText(description);
        List<UUID> who = who(novela, characterIds);
        List<Line> said = cleanLines(lines, who);
        Line first = said.isEmpty() ? null : said.getFirst();
        tx.executeWithoutResult(status -> {
            requireEpisode(novelaId, episodeId);
            Integer last = jdbc.sql("select max(position) from novela.scenes where episode_id = :episode")
                    .param("episode", episodeId).query(Integer.class).optional().orElse(null);
            int position = last == null ? 1 : last + 1;
            if (position > MAX_SCENES_PER_EPISODE) {
                throw ApiException.unprocessable("novela_scene_invalid",
                        "Um episódio tem no máximo %d cenas.".formatted(MAX_SCENES_PER_EPISODE)).withMessageKey("novela_scene_invalid.5").withArgs(MAX_SCENES_PER_EPISODE);
            }
            jdbc.sql("""
                            insert into novela.scenes (id, episode_id, position, description, narration, character_ids,
                                                       speaker_id, voice, lines, updated_at)
                            values (:id, :episode, :position, :description, :narration, :characters, :speaker, :voice,
                                    cast(:lines as jsonb), :now)
                            """)
                    .param("id", UUID.randomUUID()).param("episode", episodeId).param("position", position)
                    .param("description", text).param("narration", caption(said))
                    .param("characters", who.toArray(new UUID[0])).param("speaker", first == null ? null : first.speakerId())
                    .param("voice", first == null ? null : first.voice()).param("lines", json(said))
                    .param("now", now()).update();
        });
        return script(ownerId, bookId);
    }

    /** O máximo de cenas num episódio feito à mão (um minuto). */
    static final int MAX_SCENES_PER_EPISODE = 12;

    /** Um episódio vazio, no fim do roteiro, para o autor encher de cenas à mão. */
    public Script addEpisode(UUID ownerId, UUID bookId, String title) {
        novelas.get(ownerId, bookId);
        String name = title == null ? "" : title.strip();
        if (name.isEmpty() || name.length() > 80) {
            throw ApiException.unprocessable("novela_episode_invalid", "Dê um nome ao episódio, em até 80 caracteres.");
        }
        UUID novelaId = novelaId(bookId);
        if (novelaId == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        tx.executeWithoutResult(status -> {
            Integer last = jdbc.sql("select max(number) from novela.episodes where novela_id = :novela")
                    .param("novela", novelaId).query(Integer.class).optional().orElse(null);
            jdbc.sql("""
                            insert into novela.episodes (id, novela_id, number, title, synopsis, created_at, updated_at)
                            values (:id, :novela, :number, :title, null, :now, :now)
                            """)
                    .param("id", UUID.randomUUID()).param("novela", novelaId).param("number", last == null ? 1 : last + 1)
                    .param("title", name).param("now", now()).update();
        });
        return script(ownerId, bookId);
    }

    /** Apaga o roteiro inteiro (episódios, cenas e os vídeos delas); quadros ficam na galeria e filmes continuam. */
    public Script deleteScript(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        if (novelaId == null) {
            return script(ownerId, bookId);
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
        return script(ownerId, bookId);
    }

    /** Limpa os momentos sugeridos pela IA; os episódios já escritos a partir deles ficam. */
    public Script clearMoments(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        if (novelaId != null) {
            jdbc.sql("delete from novela.moments where novela_id = :novela").param("novela", novelaId).update();
        }
        return script(ownerId, bookId);
    }

    private static String sceneText(String description) {
        String text = description == null ? "" : description.strip();
        if (text.isEmpty() || text.length() > 400) {
            throw ApiException.unprocessable("novela_scene_invalid", "Descreva a cena em até 400 caracteres.").withMessageKey("novela_scene_invalid.3");
        }
        return text;
    }

    private static List<UUID> who(NovelaService.Novela novela, List<UUID> characterIds) {
        List<UUID> cast = novela.cast().stream().map(NovelaService.CastMember::characterId).toList();
        return characterIds == null ? List.of()
                : characterIds.stream().distinct().filter(cast::contains).limit(4).toList();
    }

    /**
     * As falas limpas: sem fala vazia, texto até 160 e voz até 80 caracteres; quem fala precisa estar na cena (senão
     * vira o narrador).
     */
    static List<Line> cleanLines(List<Line> lines, List<UUID> who) {
        if (lines == null) {
            return List.of();
        }
        List<Line> out = new ArrayList<>();
        for (Line line : lines) {
            String text = line == null || line.text() == null ? "" : line.text().strip();
            if (text.isEmpty()) {
                continue;
            }
            if (text.length() > MAX_LINE) {
                throw ApiException.unprocessable("novela_scene_invalid", "Cada fala tem até 160 caracteres.").withMessageKey("novela_scene_invalid.2");
            }
            String voice = line.voice() == null ? "" : line.voice().strip();
            if (voice.length() > 80) {
                throw ApiException.unprocessable("novela_scene_invalid", "Descreva a voz em até 80 caracteres.").withMessageKey("novela_scene_invalid.4");
            }
            UUID speaker = line.speakerId() != null && who.contains(line.speakerId()) ? line.speakerId() : null;
            out.add(new Line(speaker, text, voice.isEmpty() ? null : voice));
        }
        if (out.size() > MAX_LINES) {
            throw ApiException.unprocessable("novela_scene_invalid",
                    "Uma cena tem no máximo %d falas.".formatted(MAX_LINES)).withMessageKey("novela_scene_invalid.6").withArgs(MAX_LINES);
        }
        return out;
    }

    /** A legenda da cena: as falas juntas, na ordem. */
    static String caption(List<Line> lines) {
        String text = String.join(" ", lines.stream().map(Line::text).toList());
        return text.length() > MAX_CAPTION ? text.substring(0, MAX_CAPTION) : text;
    }

    private static String json(List<Line> lines) {
        return JSON.writeValueAsString(lines);
    }

    private static List<Line> lines(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(JSON.readValue(json, Line[].class));
    }

    /**
     * O quadro da cena (conta como ilustração). Gerar de novo volta a esperar a aprovação.
     *
     * @param reference {@code sheets} ou {@code portraits}; null = a escolha guardada da cena
     * @param change    o que mudar no quadro atual (ajusta em vez de gerar do zero); vazio = do zero
     */
    public Scene frame(UUID ownerId, UUID bookId, UUID sceneId, String reference, String change) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        if (reference != null && !Storyboards.REFERENCES.contains(reference)) {
            throw ApiException.unprocessable("novela_frame_reference_invalid", "Escolha folha ou retrato.");
        }
        String chosen = reference == null ? scene.frameReference() : reference;
        String what = change == null ? "" : change.strip();
        if (!what.isEmpty() && scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro antes de pedir uma mudança nele.").withMessageKey("novela_frame_missing.1");
        }
        Map<UUID, NovelaService.CastMember> cast = new LinkedHashMap<>();
        novela.cast().forEach(m -> cast.put(m.characterId(), m));
        List<UUID> sheets = scene.characterIds().stream().map(cast::get)
                .filter(m -> m != null && m.approved() && m.sheetImageId() != null)
                .map(NovelaService.CastMember::sheetImageId).toList();
        UUID universeId = universeOf(ownerId, bookId);
        Storyboards.Frame frame = storyboards.frame(ownerId, universeId, scene.characterIds(), sheets,
                scene.description(), novela.style(), chosen, what.isEmpty() ? null : scene.frameImageId(), what);
        jdbc.sql("""
                        update novela.scenes set frame_image_id = :image, frame_approved_at = null,
                               frame_reference = :reference, updated_at = :now
                         where id = :id
                        """)
                .param("image", frame.imageId()).param("reference", chosen).param("now", now()).param("id", sceneId)
                .update();
        return scene(ownerId, bookId, sceneId);
    }

    @Transactional
    public Scene approveFrame(UUID ownerId, UUID bookId, UUID sceneId, boolean approved) {
        novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        if (scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro da cena antes de aprovar.").withMessageKey("novela_frame_missing.2");
        }
        jdbc.sql("update novela.scenes set frame_approved_at = :at, updated_at = :now where id = :id")
                .param("at", approved ? now() : null).param("now", now()).param("id", sceneId).update();
        return scene(ownerId, bookId, sceneId);
    }

    /** Manda o quadro aprovado para virar vídeo; o {@link VideoJobs} acompanha até ficar pronto. */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId) {
        return requestVideo(ownerId, bookId, sceneId, null);
    }

    /**
     * @param change ao refazer: o que mudar no movimento (até 300 caracteres); vai no pedido ao gerador de vídeo
     */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId, String change) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = scene(ownerId, bookId, sceneId);
        String what = change == null ? "" : change.strip();
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_video_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        if (!scene.frameApproved()) {
            throw ApiException.unprocessable("novela_frame_not_approved",
                    "Aprove o quadro da cena antes do vídeo: é dele que o vídeo sai.");
        }
        if ("queued".equals(scene.videoState())) {
            throw ApiException.conflict("novela_video_running", "O vídeo desta cena já está sendo feito.", Map.of());
        }
        String apiKey = keys.keyFor(ownerId).orElse(null);
        if (video.outOfCredit(apiKey)) {
            throw apiKey == null ? VideoModel.noCredit() : VideoModel.noOwnCredit();
        }
        UUID universeId = universeOf(ownerId, bookId);
        String image = universes.imageReference(universeId, scene.frameImageId())
                .map(ref -> ref.startsWith("https://") ? ref : "data:image/jpeg;base64," + ref)
                .orElseThrow(() -> ApiException.unprocessable("novela_frame_missing", "O quadro não está mais na galeria.").withMessageKey("novela_frame_missing.4"));
        VideoModel.Shot shot = video.usesReferences() ? shot(scene, what, image, novela, universeId)
                : new VideoModel.Shot(motionPrompt(scene, what), image, List.of());
        VideoModel.Job job = video.submit(new VideoModel.Shot(shot.prompt(), shot.frame(), shot.references(), apiKey));
        jdbc.sql("""
                        update novela.scenes set video_status = 'queued', video_status_url = :status,
                               video_response_url = :response, video_error = null, video_requested_at = :now,
                               video_seconds = :seconds, video_own_key = :own, updated_at = :now
                         where id = :id
                        """)
                .param("status", job.statusUrl()).param("response", job.responseUrl()).param("now", now())
                .param("own", apiKey != null)
                .param("seconds", video.seconds()).param("id", sceneId).update();
        log.info("Vídeo pedido para a cena {} ({}, {} s)", sceneId, video.model(), video.seconds());
        return scene(ownerId, bookId, sceneId);
    }

    /** O movimento da cena: a descrição do autor e um pedido de câmera calma, sem texto na tela. */
    static String motionPrompt(Scene scene, String change) {
        String base = scene.description() + " Smooth natural motion, subtle camera movement, consistent characters, "
                + "cinematic lighting, no text on screen.";
        return change == null || change.isBlank() ? base : base + " Important change from the previous attempt: " + change;
    }

    /** O estilo da novela, em palavras para o gerador de vídeo. */
    static String styleWords(String style) {
        return switch (style == null ? "" : style) {
            case "anime" -> "anime style animation";
            case "render3d" -> "3D animated film style";
            case "watercolor" -> "watercolor animation style";
            case "comic" -> "comic book animation style";
            default -> "photorealistic live-action";
        };
    }

    /** Quem aparece, na ordem da cena, com a folha aprovada (vira {@code @Image2}, {@code @Image3}…). */
    record Cast(String name, String reference) {
    }

    /**
     * O pedido com referências (Seedance): o quadro aprovado guia a composição ({@code @Image1}), a folha de cada
     * personagem guia o rosto e o corpo ({@code @Image2}…), e a narração é dita em português por quem fala, com a voz
     * descrita. Sem legenda no vídeo: a legenda entra no app e no filme.
     */
    private VideoModel.Shot shot(Scene scene, String change, String frame, NovelaService.Novela novela,
                                 UUID universeId) {
        Map<UUID, NovelaService.CastMember> members = new LinkedHashMap<>();
        novela.cast().forEach(m -> members.put(m.characterId(), m));
        List<Cast> cast = new ArrayList<>();
        for (UUID id : scene.characterIds()) {
            NovelaService.CastMember member = members.get(id);
            if (member == null || !member.approved() || member.sheetImageId() == null) {
                continue;
            }
            universes.imageReference(universeId, member.sheetImageId())
                    .map(ref -> ref.startsWith("https://") ? ref : "data:image/jpeg;base64," + ref)
                    .ifPresent(ref -> cast.add(new Cast(member.name(), ref)));
        }
        Map<UUID, String> names = new LinkedHashMap<>();
        members.forEach((id, member) -> names.put(id, member.name()));
        return new VideoModel.Shot(referencePrompt(scene, change, novela.style(), cast, names), frame,
                cast.stream().map(Cast::reference).toList());
    }

    /** As falas da cena; a cena antiga (sem lista) tem uma só, a narração. */
    static List<Line> spoken(Scene scene) {
        if (scene.lines() != null && !scene.lines().isEmpty()) {
            return scene.lines();
        }
        String line = scene.narration() == null ? "" : scene.narration().strip();
        return line.isEmpty() ? List.of() : List.of(new Line(scene.speakerId(), line, scene.voice()));
    }

    /**
     * @param names o nome de cada personagem do elenco (para dizer quem fala cada fala)
     */
    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names) {
        StringBuilder out = new StringBuilder();
        out.append("Cinematic vertical short drama shot, ").append(styleWords(style)).append(". ");
        out.append("@Image1 is the storyboard frame: keep its composition, setting, lighting and clothing. ");
        for (int i = 0; i < cast.size(); i++) {
            out.append(cast.get(i).name()).append(" looks exactly like @Image").append(i + 2)
                    .append(" (same face, hair and body; clothing as in @Image1). ");
        }
        out.append("Scene: ").append(scene.description()).append(' ');
        List<Line> lines = spoken(scene);
        if (lines.size() > 1) {
            out.append("Dialogue, in this exact order, each line by its own distinct voice: ");
        }
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            String speaker = line.speakerId() == null ? null : names.get(line.speakerId());
            String voice = line.voice() == null || line.voice().isBlank() ? "" : ", with " + line.voice().strip();
            if (i > 0) {
                out.append("Then ");
            }
            if (speaker != null) {
                out.append(speaker).append(" says in ").append(spokenLanguage()).append(", lips moving in sync").append(voice)
                        .append(": \"").append(line.text()).append("\" ");
            } else {
                out.append("Voice-over narration in ").append(spokenLanguage())
                        .append(voice.isEmpty() ? ", calm narrator voice" : voice).append(": \"").append(line.text())
                        .append("\" ");
            }
        }
        out.append("Natural ambient sound matching the scene. No text, no subtitles on screen.");
        if (change != null && !change.isBlank()) {
            out.append(" Important change from the previous attempt: ").append(change.strip());
        }
        return out.toString();
    }

    /** A língua falada no vídeo: a de quem usa o app (inglês para quem usa em inglês). */
    private static String spokenLanguage() {
        return AppLocale.EN.equals(AppLocale.current())
                ? "English" : "Brazilian Portuguese";
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    // ===== organizar: apagar e mover =====

    /**
     * Apaga o episódio e as cenas dele; os vídeos das cenas são apagados, os quadros ficam na galeria e os filmes já
     * montados continuam. Os outros episódios são renumerados na ordem em que estão.
     */
    public Script deleteEpisode(UUID ownerId, UUID bookId, UUID episodeId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        List<String> clips = tx.execute(status -> {
            requireEpisode(novelaId, episodeId);
            List<String> urls = jdbc.sql("""
                            select video_url from novela.scenes where episode_id = :episode and video_url is not null
                            """)
                    .param("episode", episodeId).query(String.class).list();
            jdbc.sql("delete from novela.episodes where id = :id").param("id", episodeId).update();
            order(novelaId, episodeIds(novelaId));
            return urls;
        });
        deleteClips(clips);
        return script(ownerId, bookId);
    }

    /** Apaga a cena (e o vídeo dela); as outras do episódio fecham o espaço. */
    public Script deleteScene(UUID ownerId, UUID bookId, UUID sceneId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        String clip = tx.execute(status -> {
            UUID episodeId = episodeOf(novelaId, sceneId);
            String url = jdbc.sql("select video_url from novela.scenes where id = :id").param("id", sceneId)
                    .query(String.class).optional().orElse(null);
            jdbc.sql("delete from novela.scenes where id = :id").param("id", sceneId).update();
            place(episodeId, sceneIds(episodeId));
            return url;
        });
        deleteClips(clip == null ? List.of() : List.of(clip));
        return script(ownerId, bookId);
    }

    /**
     * Leva o episódio para a posição dada (1 = o primeiro). Escrever um capítulo de novo volta os episódios para a
     * ordem do livro.
     */
    public Script moveEpisode(UUID ownerId, UUID bookId, UUID episodeId, int position) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        tx.executeWithoutResult(status -> {
            requireEpisode(novelaId, episodeId);
            order(novelaId, moved(episodeIds(novelaId), episodeId, position));
        });
        return script(ownerId, bookId);
    }

    /** Leva a cena para a posição dada dentro do episódio (1 = a primeira). */
    public Script moveScene(UUID ownerId, UUID bookId, UUID sceneId, int position) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        tx.executeWithoutResult(status -> {
            UUID episodeId = episodeOf(novelaId, sceneId);
            place(episodeId, moved(sceneIds(episodeId), sceneId, position));
        });
        return script(ownerId, bookId);
    }

    /** A lista com o item na posição pedida (1 = o primeiro; fora da faixa vai para a ponta). */
    static List<UUID> moved(List<UUID> ids, UUID id, int position) {
        List<UUID> out = new ArrayList<>(ids);
        out.remove(id);
        out.add(Math.clamp(position - 1L, 0, out.size()), id);
        return out;
    }

    private void requireEpisode(UUID novelaId, UUID episodeId) {
        Boolean found = jdbc.sql("""
                        select exists(select 1 from novela.episodes where id = :id and novela_id = :novela)
                        """)
                .param("id", episodeId).param("novela", novelaId).query(Boolean.class).single();
        if (novelaId == null || !Boolean.TRUE.equals(found)) {
            throw ApiException.notFound("novela_episode_not_found", "Episódio não encontrado.");
        }
    }

    private UUID episodeOf(UUID novelaId, UUID sceneId) {
        return jdbc.sql("""
                        select s.episode_id from novela.scenes s join novela.episodes e on e.id = s.episode_id
                         where s.id = :id and e.novela_id = :novela
                        """)
                .param("id", sceneId).param("novela", novelaId).query(UUID.class).optional()
                .orElseThrow(() -> ApiException.notFound("novela_scene_not_found", "Cena não encontrada."));
    }

    private List<UUID> episodeIds(UUID novelaId) {
        return jdbc.sql("select id from novela.episodes where novela_id = :novela order by number")
                .param("novela", novelaId).query(UUID.class).list();
    }

    private List<UUID> sceneIds(UUID episodeId) {
        return jdbc.sql("select id from novela.scenes where episode_id = :episode order by position")
                .param("episode", episodeId).query(UUID.class).list();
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

    // ===== filmes =====

    /**
     * Monta um filme com as cenas prontas escolhidas, na ordem dada (de qualquer episódio). A montagem roda em segundo
     * plano no ffmpeg isolado (não gasta com o fornecedor de vídeo); consulte o roteiro até ficar pronto.
     *
     * @param title vazio = "Filme" com a data
     */
    public Film createFilm(UUID ownerId, UUID bookId, String title, List<UUID> sceneIds) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        List<UUID> ids = sceneIds == null ? List.of() : sceneIds.stream().distinct().toList();
        if (novelaId == null || ids.isEmpty() || ids.size() > MAX_FILM_SCENES) {
            throw ApiException.unprocessable("film_scenes_invalid",
                    "Escolha de 1 a %d cenas com o vídeo pronto.".formatted(MAX_FILM_SCENES)).withMessageKey("film_scenes_invalid.1").withArgs(MAX_FILM_SCENES);
        }
        Map<UUID, Object[]> ready = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.id, s.video_url, s.narration, s.video_seconds
                          from novela.scenes s join novela.episodes e on e.id = s.episode_id
                         where e.novela_id = :novela and s.id = any(:ids) and s.video_status = 'ready'
                           and s.video_url is not null
                        """)
                .param("novela", novelaId).param("ids", ids.toArray(new UUID[0]))
                .query((rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4) == null ? video.seconds() : rs.getInt(4)})
                .list().forEach(row -> ready.put((UUID) row[0], row));
        if (ready.size() != ids.size()) {
            throw ApiException.unprocessable("film_scenes_invalid",
                    "Só entram no filme cenas desta novela com o vídeo pronto.").withMessageKey("film_scenes_invalid.2");
        }
        Boolean busy = jdbc.sql("""
                        select exists(select 1 from novela.films where novela_id = :novela and status = 'rendering'
                                         and updated_at > :limit)
                        """)
                .param("novela", novelaId).param("limit", Timestamp.from(Instant.now(clock).minus(FILM_GIVE_UP)))
                .query(Boolean.class).single();
        if (Boolean.TRUE.equals(busy)) {
            throw ApiException.conflict("film_running", "Já tem um filme sendo montado. Espere ele ficar pronto.", Map.of());
        }
        List<VideoStorage.FilmScene> scenes = ids.stream()
                .map(id -> new VideoStorage.FilmScene((String) ready.get(id)[1], (String) ready.get(id)[2])).toList();
        double seconds = ids.stream().mapToDouble(id -> ((Number) ready.get(id)[3]).doubleValue()).sum();
        String name = title == null || title.isBlank() ? "Filme de " + java.time.format.DateTimeFormatter
                .ofPattern("dd/MM HH:mm").withZone(java.time.ZoneId.of("America/Sao_Paulo")).format(Instant.now(clock))
                : title.strip();
        if (name.length() > 80) {
            name = name.substring(0, 80);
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
        return film(novelaId, filmId);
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

    /** Apaga o filme (e o arquivo). As cenas continuam. */
    @Transactional
    public void deleteFilm(UUID ownerId, UUID bookId, UUID filmId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = novelaId(bookId);
        Film film = novelaId == null ? null : film(novelaId, filmId);
        if (film == null) {
            throw ApiException.notFound("film_not_found", "Filme não encontrado.");
        }
        jdbc.sql("delete from novela.films where id = :id").param("id", filmId).update();
        if (film.url() != null) {
            videos.delete(film.url());
        }
    }

    private static final String FILM_SELECT = """
            select id, title, scene_ids, status, url, error, seconds, created_at, updated_at from novela.films""";

    private List<Film> films(UUID novelaId) {
        return jdbc.sql(FILM_SELECT + " where novela_id = :novela order by created_at desc limit 30")
                .param("novela", novelaId).query((rs, i) -> filmOf(rs)).list();
    }

    private Film film(UUID novelaId, UUID filmId) {
        return jdbc.sql(FILM_SELECT + " where novela_id = :novela and id = :id")
                .param("novela", novelaId).param("id", filmId).query((rs, i) -> filmOf(rs)).optional().orElse(null);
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
        java.math.BigDecimal seconds = rs.getBigDecimal("seconds");
        return new Film(rs.getObject("id", UUID.class), rs.getString("title"), uuids(rs.getArray("scene_ids")), status,
                rs.getString("url"), error, seconds == null ? null : seconds.doubleValue(),
                rs.getTimestamp("created_at").toInstant());
    }

    // ===== leitura =====

    private List<Episode> episodes(UUID novelaId, UUID universeId) {
        Map<UUID, String> sheetUrls = new LinkedHashMap<>();
        List<Episode> episodes = new ArrayList<>();
        List<Object[]> rows = jdbc.sql("""
                        select id, number, title, synopsis, approved_at, chapter_id, chapter_title
                          from novela.episodes
                         where novela_id = :novela order by number
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> new Object[]{rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("title"), rs.getString("synopsis"), rs.getTimestamp("approved_at"),
                        rs.getObject("chapter_id", UUID.class), rs.getString("chapter_title")})
                .list();
        for (Object[] row : rows) {
            UUID id = (UUID) row[0];
            List<Scene> scenes = jdbc.sql(SCENE_SELECT + " where s.episode_id = :episode order by s.position")
                    .param("episode", id).query((rs, i) -> sceneOf(rs, universeId, sheetUrls)).list();
            episodes.add(new Episode(id, (int) row[1], (String) row[2], (String) row[3], row[4] != null,
                    (UUID) row[5], (String) row[6], scenes));
        }
        return episodes;
    }

    private static final String SCENE_SELECT = """
            select s.id, s.position, s.description, s.narration, s.character_ids, s.frame_image_id, s.frame_approved_at,
                   s.video_status, s.video_url, s.video_error, s.frame_reference, s.speaker_id, s.voice, s.lines
              from novela.scenes s""";

    private Scene sceneOf(ResultSet rs, UUID universeId, Map<UUID, String> cache) throws SQLException {
        UUID frame = rs.getObject("frame_image_id", UUID.class);
        String frameUrl = frame == null || universeId == null ? null
                : cache.computeIfAbsent(frame, f -> universes.imageUrl(universeId, f).orElse(null));
        return new Scene(rs.getObject("id", UUID.class), rs.getInt("position"), rs.getString("description"),
                rs.getString("narration"), uuids(rs.getArray("character_ids")), frameUrl == null ? null : frame,
                frameUrl, frameUrl != null && rs.getTimestamp("frame_approved_at") != null,
                rs.getString("video_status"), rs.getString("video_url"), rs.getString("video_error"),
                rs.getString("frame_reference"), rs.getObject("speaker_id", UUID.class), rs.getString("voice"),
                lines(rs.getString("lines")));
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

    private Map<UUID, Universes.KnownEntity> known(UUID bookId, UUID ownerId) {
        Map<UUID, Universes.KnownEntity> known = new LinkedHashMap<>();
        manuscripts.bookBrief(ownerId, bookId)
                .ifPresent(book -> universes.entities(book.universeId()).forEach(e -> known.put(e.id(), e)));
        return known;
    }

    /** O personagem para a IA do roteiro: idade, outros nomes e os traços da ficha (para não trocar ninguém). */
    static NovelaScripts.CastMember castMember(NovelaService.CastMember member,
                                               Map<UUID, Universes.KnownEntity> known) {
        Universes.KnownEntity entity = known.get(member.characterId());
        if (entity == null) {
            return new NovelaScripts.CastMember(member.characterId(), member.name(), null);
        }
        Universes.Trait age = entity.appearance().get("apparentAge");
        String look = entity.appearance().entrySet().stream().filter(e -> !"apparentAge".equals(e.getKey()))
                .map(e -> e.getValue().label() != null && !e.getValue().label().isBlank() ? e.getValue().label()
                        : e.getValue().value())
                .filter(v -> v != null && !v.isBlank()).collect(java.util.stream.Collectors.joining(", "));
        List<String> aliases = entity.aliases() == null ? List.of()
                : entity.aliases().stream().filter(a -> a != null && !a.isBlank() && !a.equalsIgnoreCase(member.name()))
                .limit(6).toList();
        return new NovelaScripts.CastMember(member.characterId(), member.name(), age == null ? null : age.label(),
                aliases, look.length() > 240 ? look.substring(0, 240) : look);
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
