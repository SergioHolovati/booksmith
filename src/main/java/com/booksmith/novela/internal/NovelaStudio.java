package com.booksmith.novela.internal;

import com.booksmith.assist.api.NovelaScripts;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.novela.internal.NovelaModel.Line;
import com.booksmith.novela.internal.NovelaModel.Moment;
import com.booksmith.novela.internal.NovelaModel.Scene;
import com.booksmith.novela.internal.NovelaModel.Script;
import com.booksmith.universe.api.Universes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.booksmith.novela.internal.SceneLines.blankToNull;
import static com.booksmith.novela.internal.SceneLines.caption;
import static com.booksmith.novela.internal.SceneLines.cleanLines;
import static com.booksmith.novela.internal.SceneLines.json;
import static com.booksmith.novela.internal.SceneLines.sceneText;
import static com.booksmith.novela.internal.SceneLines.who;

/**
 * O roteiro da novela: a IA escreve (do livro, de um capítulo ou dos momentos que ela separou) e o autor edita
 * episódios e cenas. A leitura fica no {@link NovelaReads}; o quadro e o vídeo de cada cena, no {@link SceneVideos};
 * apagar e mover, no {@link NovelaOrganizer}; os filmes, no {@link NovelaFilms}.
 */
@Slf4j
@Service
public class NovelaStudio {

    /** O máximo de cenas num episódio feito à mão (um minuto). */
    static final int MAX_SCENES_PER_EPISODE = 12;
    private static final int MAX_EPISODE_TITLE = 80;
    private static final int MAX_LOOK = 240;
    private static final int MAX_ALIASES = 6;

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final NovelaScripts scripts;
    private final Manuscripts manuscripts;
    private final Clock clock;
    private final TransactionTemplate tx;

    NovelaStudio(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, NovelaScripts scripts,
                 Manuscripts manuscripts, Clock clock, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.scripts = scripts;
        this.manuscripts = manuscripts;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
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
        List<NovelaScripts.Episode> written = scripts.write(ownerId, bookId, novela.style(), cast, episodes, chapterId,
                novela.kids());
        Chapter chapter = chapterId == null ? null : chapter(ownerId, bookId, chapterId);
        UUID novelaId = reads.novelaId(bookId);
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
        return reads.script(ownerId, bookId);
    }

    /**
     * Um episódio por momento escolhido (na ordem dos momentos no livro). Escrever de novo um momento troca só o
     * episódio dele; os outros ficam.
     */
    public Script writeFromMoments(UUID ownerId, UUID bookId, List<UUID> momentIds) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        List<NovelaScripts.CastMember> cast = scriptCast(ownerId, bookId, novela);
        UUID novelaId = reads.novelaId(bookId);
        List<UUID> ids = momentIds == null ? List.of() : momentIds.stream().distinct().toList();
        if (novelaId == null || ids.isEmpty() || ids.size() > NovelaScripts.MAX_EPISODES) {
            throw ApiException.unprocessable("novela_script_invalid",
                    "Escolha de 1 a %d momentos.".formatted(NovelaScripts.MAX_EPISODES)).withMessageKey("novela_script_invalid.3").withArgs(NovelaScripts.MAX_EPISODES);
        }
        List<Moment> chosen = reads.moments(novelaId).stream().filter(m -> ids.contains(m.id())).toList();
        if (chosen.size() != ids.size()) {
            throw ApiException.unprocessable("novela_moment_not_found",
                    "Um dos momentos escolhidos não existe mais. Separe os momentos de novo.");
        }
        List<NovelaScripts.Moment> input = chosen.stream().map(m -> new NovelaScripts.Moment(m.chapterId(),
                m.chapterPosition() == null ? 0 : m.chapterPosition(), m.chapterTitle(), m.title(), m.summary(),
                m.excerpt(), m.characterIds())).toList();
        List<NovelaScripts.Episode> written = scripts.writeFromMoments(ownerId, bookId, novela.style(), cast, input,
                novela.kids());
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
        return reads.script(ownerId, bookId);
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
        Map<UUID, Universes.KnownEntity> known = reads.known(bookId, ownerId);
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
                                                         screenplay, created_at, updated_at)
                            values (:id, :novela, :number, :title, :synopsis, :chapter, :position, :chapterTitle,
                                    :moment, :momentPosition, :screenplay, :now, :now)
                            """)
                    .param("id", episodeId).param("novela", novelaId).param("number", number++)
                    .param("chapter", chapter == null ? null : chapter.id())
                    .param("position", chapter == null ? null : chapter.position())
                    .param("chapterTitle", chapter == null ? null : chapter.title())
                    .param("moment", source.momentId()).param("momentPosition", source.momentPosition())
                    .param("title", episode.title().isBlank() ? "Episódio" : episode.title())
                    .param("synopsis", episode.synopsis()).param("screenplay", episode.screenplay())
                    .param("now", now).update();
            insertScenes(episodeId, episode.scenes(), now);
        }
        renumber(novelaId);
    }

    /** As cenas escritas pela IA, na ordem, no fim do episódio (que está vazio). */
    private void insertScenes(UUID episodeId, List<NovelaScripts.Scene> scenes, Timestamp now) {
        int position = 1;
        for (NovelaScripts.Scene scene : scenes) {
                jdbc.sql("""
                                insert into novela.scenes (id, episode_id, position, description, narration, character_ids,
                                                           speaker_id, voice, lines, camera_shot, camera_move, lighting,
                                                           seconds, updated_at)
                                values (:id, :episode, :position, :description, :narration, :characters, :speaker,
                                        :voice, cast(:lines as jsonb), :shot, :move, :lighting, :seconds, :now)
                                """)
                        .param("shot", scene.cameraShot()).param("move", scene.cameraMove())
                        .param("seconds", scene.seconds())
                        .param("lighting", scene.lighting())
                        .param("id", UUID.randomUUID()).param("episode", episodeId).param("position", position++)
                        .param("description", scene.description()).param("narration", scene.narration())
                        .param("speaker", scene.speakerId()).param("voice", blankToNull(scene.voice()))
                        .param("lines", json(scene.narration() == null || scene.narration().isBlank() ? List.of()
                                : List.of(new Line(scene.speakerId(), scene.narration(), blankToNull(scene.voice())))))
                        .param("characters", scene.characterIds().toArray(new UUID[0])).param("now", now).update();
            keepVoice(episodeId, scene.speakerId(), scene.voice(), now);
        }
    }

    /**
     * A primeira voz que a IA descreve para um personagem vira a voz fixa dele (a mesma em todas as cenas); a que o
     * autor escreveu, ou uma que já estava, não muda.
     */
    private void keepVoice(UUID episodeId, UUID speakerId, String voice, Timestamp now) {
        String text = blankToNull(voice);
        if (speakerId == null || text == null) {
            return;
        }
        jdbc.sql("""
                        insert into novela.cast_members (novela_id, character_id, voice, updated_at)
                        select e.novela_id, :character, :voice, :now from novela.episodes e where e.id = :episode
                        on conflict (novela_id, character_id) do update
                           set voice = coalesce(novela.cast_members.voice, excluded.voice)
                        """)
                .param("character", speakerId).param("voice", text.length() > MAX_VOICE ? text.substring(0, MAX_VOICE)
                        : text).param("now", now).param("episode", episodeId).update();
    }

    /** O tamanho da voz fixa de um personagem ou do narrador. */
    static final int MAX_VOICE = 80;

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


    /**
     * A IA separa os momentos do livro (ou do capítulo) que rendem cena. Separar de novo troca os momentos daquele
     * capítulo (ou todos, no livro inteiro); episódios já escritos ficam. Gasta um uso de IA.
     */
    public Script findMoments(UUID ownerId, UUID bookId, UUID chapterId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Map<UUID, Universes.KnownEntity> known = reads.known(bookId, ownerId);
        List<NovelaScripts.CastMember> cast = novela.cast().stream().map(m -> castMember(m, known)).toList();
        List<NovelaScripts.Moment> found = scripts.moments(ownerId, bookId, cast, chapterId);
        UUID novelaId = reads.novelaId(bookId);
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
        return reads.script(ownerId, bookId);
    }


    /** O autor reescreve a cena. Mudar a descrição ou quem aparece desaprova o quadro (ele não mostra mais a cena). */
    @Transactional
    public Scene editScene(UUID ownerId, UUID bookId, UUID sceneId, String description, String narration,
                           List<UUID> characterIds) {
        Scene current = reads.scene(ownerId, bookId, sceneId);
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
        if (line.length() > SceneLines.MAX_LINE) {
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
        Scene current = reads.scene(ownerId, bookId, sceneId);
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
        return reads.scene(ownerId, bookId, sceneId);
    }

    static final int MAX_LIGHTING = 120;

    /**
     * A direção da cena: o plano, o movimento da câmera e a luz. Vão no pedido ao gerador de vídeo e no quadro; o
     * quadro aprovado continua aprovado (o autor gera de novo se quiser outro enquadramento).
     *
     * @throws ApiException 422 {@code novela_direction_invalid}
     */
    @Transactional
    public Scene direct(UUID ownerId, UUID bookId, UUID sceneId, String shot, String move, String lighting) {
        return direct(ownerId, bookId, sceneId, shot, move, lighting, null);
    }

    /** Com a duração da cena (5, 10 ou 15 segundos; null = a do gerador). */
    @Transactional
    public Scene direct(UUID ownerId, UUID bookId, UUID sceneId, String shot, String move, String lighting,
                        Integer seconds) {
        novelas.get(ownerId, bookId);
        reads.scene(ownerId, bookId, sceneId);
        String s = blankToNull(shot);
        String m = blankToNull(move);
        String l = blankToNull(lighting == null ? null : lighting.strip());
        if ((s != null && !NovelaScripts.SHOTS.contains(s)) || (m != null && !NovelaScripts.MOVES.contains(m))
                || (l != null && l.length() > MAX_LIGHTING)
                || (seconds != null && !NovelaScripts.SECONDS.contains(seconds))) {
            throw ApiException.unprocessable("novela_direction_invalid",
                    "Escolha o plano, a câmera e a duração da lista e descreva a luz em até 120 caracteres.");
        }
        jdbc.sql("""
                        update novela.scenes set camera_shot = :shot, camera_move = :move, lighting = :lighting,
                               seconds = :seconds, updated_at = :now
                         where id = :id
                        """)
                .param("shot", s).param("move", m).param("lighting", l).param("seconds", seconds)
                .param("now", now()).param("id", sceneId)
                .update();
        return reads.scene(ownerId, bookId, sceneId);
    }

    /**
     * O autor ajusta o roteiro do episódio (a etapa 1). As cenas já feitas ficam; para refazê-las a partir do roteiro
     * novo, ele pede as cenas de novo.
     *
     * @throws ApiException 422 {@code novela_screenplay_invalid} (mais que {@link NovelaScripts#MAX_SCREENPLAY})
     */
    public Script editScreenplay(UUID ownerId, UUID bookId, UUID episodeId, String screenplay) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        String text = screenplay == null ? "" : screenplay.strip();
        if (text.length() > NovelaScripts.MAX_SCREENPLAY) {
            throw ApiException.unprocessable("novela_screenplay_invalid",
                    "O roteiro do episódio tem no máximo %d caracteres.".formatted(NovelaScripts.MAX_SCREENPLAY))
                    .withArgs(NovelaScripts.MAX_SCREENPLAY);
        }
        reads.requireEpisode(novelaId, episodeId);
        jdbc.sql("update novela.episodes set screenplay = :text, updated_at = :now where id = :id")
                .param("text", text.isEmpty() ? null : text).param("now", now()).param("id", episodeId).update();
        return reads.script(ownerId, bookId);
    }

    /**
     * A etapa 2: as cenas do episódio a partir do roteiro dele. Troca as cenas que havia (os quadros e vídeos ficam
     * na galeria). Gasta um uso de IA.
     *
     * @throws ApiException 422 {@code novela_screenplay_empty}; 429 sem cota; 503 IA fora
     */
    public Script writeScenes(UUID ownerId, UUID bookId, UUID episodeId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        reads.requireEpisode(novelaId, episodeId);
        record Source(String title, String screenplay, UUID chapterId) {
        }
        Source source = jdbc.sql("select title, screenplay, chapter_id from novela.episodes where id = :id")
                .param("id", episodeId)
                .query((rs, i) -> new Source(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class))).single();
        if (source.screenplay() == null || source.screenplay().isBlank()) {
            throw ApiException.unprocessable("novela_screenplay_empty",
                    "Escreva o roteiro do episódio antes de gerar as cenas.");
        }
        List<NovelaScripts.CastMember> cast = scriptCast(ownerId, bookId, novela);
        List<NovelaScripts.Scene> scenes = scripts.scenes(ownerId, bookId, novela.style(), cast, source.title(),
                source.screenplay(), source.chapterId(), novela.kids());
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from novela.scenes where episode_id = :episode").param("episode", episodeId).update();
            insertScenes(episodeId, scenes, now());
        });
        log.info("Cenas do episódio {} a partir do roteiro: {}", episodeId, scenes.size());
        return reads.script(ownerId, bookId);
    }

    /** Uma cena escrita à mão, no fim do episódio. */
    public Script addScene(UUID ownerId, UUID bookId, UUID episodeId, String description, List<UUID> characterIds,
                           List<Line> lines) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        String text = sceneText(description);
        List<UUID> who = who(novela, characterIds);
        List<Line> said = cleanLines(lines, who);
        Line first = said.isEmpty() ? null : said.getFirst();
        tx.executeWithoutResult(status -> {
            reads.requireEpisode(novelaId, episodeId);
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
        return reads.script(ownerId, bookId);
    }

    /** Um episódio vazio, no fim do roteiro, para o autor encher de cenas à mão. */
    public Script addEpisode(UUID ownerId, UUID bookId, String title) {
        novelas.get(ownerId, bookId);
        String name = title == null ? "" : title.strip();
        if (name.isEmpty() || name.length() > MAX_EPISODE_TITLE) {
            throw ApiException.unprocessable("novela_episode_invalid", "Dê um nome ao episódio, em até 80 caracteres.");
        }
        UUID novelaId = reads.novelaId(bookId);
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
        return reads.script(ownerId, bookId);
    }


    /** Limpa os momentos sugeridos pela IA; os episódios já escritos a partir deles ficam. */
    public Script clearMoments(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId != null) {
            jdbc.sql("delete from novela.moments where novela_id = :novela").param("novela", novelaId).update();
        }
        return reads.script(ownerId, bookId);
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
                .filter(v -> v != null && !v.isBlank()).collect(Collectors.joining(", "));
        List<String> aliases = entity.aliases() == null ? List.of()
                : entity.aliases().stream().filter(a -> a != null && !a.isBlank() && !a.equalsIgnoreCase(member.name()))
                .limit(MAX_ALIASES).toList();
        return new NovelaScripts.CastMember(member.characterId(), member.name(), age == null ? null : age.label(),
                aliases, look.length() > MAX_LOOK ? look.substring(0, MAX_LOOK) : look);
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
