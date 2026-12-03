package com.booksmith.novela.internal;

import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import com.booksmith.novela.internal.NovelaModel.Scene;
import com.booksmith.novela.internal.ScenePrompts.Cast;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O quadro e o vídeo de cada cena. O quadro é uma imagem vertical com as folhas aprovadas do elenco, que o autor
 * aprova; o vídeo é o quadro animado no fal.ai, em segundo plano. O vídeo só sai de quadro aprovado: a imagem custa
 * centavos, o vídeo custa reais.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SceneVideos {

    private static final int MAX_CHANGE = 300;

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final Storyboards storyboards;
    private final Universes universes;
    private final VideoModel video;
    private final VideoKeys keys;
    private final Clock clock;

    /**
     * O quadro da cena (conta como ilustração). Gerar de novo volta a esperar a aprovação.
     *
     * @param reference {@code sheets} ou {@code portraits}; null = a escolha guardada da cena
     * @param change    o que mudar no quadro atual (ajusta em vez de gerar do zero); vazio = do zero
     */
    public Scene frame(UUID ownerId, UUID bookId, UUID sceneId, String reference, String change) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = reads.scene(ownerId, bookId, sceneId);
        if (reference != null && !Storyboards.REFERENCES.contains(reference)) {
            throw ApiException.unprocessable("novela_frame_reference_invalid", "Escolha folha ou retrato.");
        }
        String chosen = reference == null ? scene.frameReference() : reference;
        String what = change == null ? "" : change.strip();
        if (!what.isEmpty() && scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro antes de pedir uma mudança nele.").withMessageKey("novela_frame_missing.1");
        }
        Map<UUID, NovelaService.CastMember> cast = castById(novela);
        List<UUID> sheets = scene.characterIds().stream().map(cast::get)
                .filter(m -> m != null && m.approved() && m.sheetImageId() != null)
                .map(NovelaService.CastMember::sheetImageId).toList();
        UUID universeId = reads.universeOf(ownerId, bookId);
        Storyboards.Frame frame = storyboards.frame(ownerId, universeId, scene.characterIds(), sheets,
                scene.description(), novela.style(), chosen, what.isEmpty() ? null : scene.frameImageId(), what);
        jdbc.sql("""
                        update novela.scenes set frame_image_id = :image, frame_approved_at = null,
                               frame_reference = :reference, updated_at = :now
                         where id = :id
                        """)
                .param("image", frame.imageId()).param("reference", chosen).param("now", now()).param("id", sceneId)
                .update();
        return reads.scene(ownerId, bookId, sceneId);
    }

    @Transactional
    public Scene approveFrame(UUID ownerId, UUID bookId, UUID sceneId, boolean approved) {
        novelas.get(ownerId, bookId);
        Scene scene = reads.scene(ownerId, bookId, sceneId);
        if (scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro da cena antes de aprovar.").withMessageKey("novela_frame_missing.2");
        }
        jdbc.sql("update novela.scenes set frame_approved_at = :at, updated_at = :now where id = :id")
                .param("at", approved ? now() : null).param("now", now()).param("id", sceneId).update();
        return reads.scene(ownerId, bookId, sceneId);
    }

    /**
     * Manda o quadro aprovado para virar vídeo; o {@link VideoJobs} acompanha até ficar pronto.
     *
     * @param change ao refazer: o que mudar no movimento (até 300 caracteres); vai no pedido ao gerador de vídeo
     */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId, String change) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = reads.scene(ownerId, bookId, sceneId);
        String what = change == null ? "" : change.strip();
        if (what.length() > MAX_CHANGE) {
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
        UUID universeId = reads.universeOf(ownerId, bookId);
        String image = imageReference(universeId, scene.frameImageId())
                .orElseThrow(() -> ApiException.unprocessable("novela_frame_missing", "O quadro não está mais na galeria.").withMessageKey("novela_frame_missing.4"));
        VideoModel.Shot shot = video.usesReferences() ? shot(scene, what, image, novela, universeId)
                : new VideoModel.Shot(ScenePrompts.motionPrompt(scene, what), image, List.of());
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
        return reads.scene(ownerId, bookId, sceneId);
    }

    /** O pedido com referências: o quadro aprovado e a folha de cada personagem que aparece (ver ScenePrompts). */
    private VideoModel.Shot shot(Scene scene, String change, String frame, NovelaService.Novela novela,
                                 UUID universeId) {
        Map<UUID, NovelaService.CastMember> members = castById(novela);
        List<Cast> cast = new ArrayList<>();
        for (UUID id : scene.characterIds()) {
            NovelaService.CastMember member = members.get(id);
            if (member == null || !member.approved() || member.sheetImageId() == null) {
                continue;
            }
            imageReference(universeId, member.sheetImageId()).ifPresent(ref -> cast.add(new Cast(member.name(), ref)));
        }
        Map<UUID, String> names = new LinkedHashMap<>();
        members.forEach((id, member) -> names.put(id, member.name()));
        return new VideoModel.Shot(ScenePrompts.referencePrompt(scene, change, novela.style(), cast, names), frame,
                cast.stream().map(Cast::reference).toList());
    }

    /** A imagem para o gerador: a URL dele, ou nossos bytes como data URL (o bucket é fechado). */
    private java.util.Optional<String> imageReference(UUID universeId, UUID imageId) {
        return universes.imageReference(universeId, imageId)
                .map(ref -> ref.startsWith("https://") ? ref : "data:image/jpeg;base64," + ref);
    }

    private static Map<UUID, NovelaService.CastMember> castById(NovelaService.Novela novela) {
        Map<UUID, NovelaService.CastMember> cast = new LinkedHashMap<>();
        novela.cast().forEach(m -> cast.put(m.characterId(), m));
        return cast;
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
