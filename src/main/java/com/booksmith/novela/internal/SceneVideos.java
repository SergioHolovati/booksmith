package com.booksmith.novela.internal;

import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import com.booksmith.novela.internal.NovelaModel.Scene;
import com.booksmith.novela.internal.ScenePrompts.Cast;
import com.booksmith.novela.internal.ScenePrompts.Place;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.universe.api.CharacterAge;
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
import java.util.Base64;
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
    /** O vídeo atual vai em base64 no pedido; uma cena de 5 a 15 s fica bem abaixo disso. */
    static final int MAX_EDIT_BYTES = 40 * 1024 * 1024;

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final Storyboards storyboards;
    private final Universes universes;
    private final VideoModel video;
    private final VideoStorage videos;
    private final VideoKeys keys;
    private final NovelaWorld world;
    private final Clock clock;
    /** O saldo pré-pago (null nos testes de unidade = desligado). */
    private com.booksmith.billing.api.Wallet wallet;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWallet(com.booksmith.billing.api.Wallet wallet) {
        this.wallet = wallet;
    }

    /** O que o plano libera (null nos testes de unidade: tudo, como nos planos pagos). */
    private NovelaTiers tiers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTiers(NovelaTiers tiers) {
        this.tiers = tiers;
    }

    com.booksmith.billing.api.NovelaLimits limits(UUID ownerId) {
        return tiers == null ? com.booksmith.billing.api.NovelaLimits.PRECISE : tiers.of(ownerId);
    }

    /** A resolução do pedido: o rascunho como veio (480p); o final, a do plano (Grátis 720p, pagos 1080p). */
    String resolutionFor(UUID ownerId, String resolution) {
        return resolution != null ? resolution : tiers == null ? null : limits(ownerId).resolution();
    }

    /** A duração do vídeo da cena: a escolhida (ou a do gerador), até o máximo do plano. */
    int secondsFor(UUID ownerId, Scene scene) {
        return Math.min(video.lengthOf(scene.seconds() == null ? 0 : scene.seconds()),
                limits(ownerId).maxSceneSeconds());
    }

    /** O vídeo sai do quadro aprovado (planos com imagens) ou direto do texto (Grátis): aqui, se falta o quadro. */
    boolean needsFrame(UUID ownerId, Scene scene) {
        return limits(ownerId).images() && !scene.frameApproved();
    }

    /** Quantos créditos o vídeo usa desta conta (0 = não sai dos créditos: casa ou chave própria). */
    long walletPrice(UUID ownerId, String resolution, int seconds, boolean edit) {
        if (wallet == null || !keys.paysWithWallet(ownerId)) {
            return 0;
        }
        long credits = wallet.videoCredits(resolution, seconds, edit);
        if (credits <= 0) {
            throw ApiException.unprocessable("novela_video_unpriced", "O vídeo ainda não está liberado por créditos.");
        }
        return credits;
    }

    /** Confere os créditos para um total (episódio inteiro) antes de pedir a primeira cena. */
    void requireBalance(UUID ownerId, long credits) {
        if (credits > 0 && wallet.balance(ownerId) < credits) {
            throw new ApiException(org.springframework.http.HttpStatus.PAYMENT_REQUIRED, "wallet_insufficient",
                    "Créditos insuficientes para o episódio. Compre mais em Créditos.",
                    Map.of("priceCredits", credits, "balanceCredits", wallet.balance(ownerId)));
        }
    }

    /**
     * O quadro da cena (conta como ilustração). Gerar de novo volta a esperar a aprovação.
     *
     * @param reference {@code sheets} ou {@code portraits}; null = a escolha guardada da cena
     * @param change    o que mudar no quadro atual (ajusta em vez de gerar do zero); vazio = do zero
     */
    /** Confere o pedido do quadro antes de pôr na fila (os mesmos erros de quando gera, na hora). */
    public void checkFrame(UUID ownerId, UUID bookId, UUID sceneId, String reference, String change) {
        novelas.get(ownerId, bookId);
        Scene scene = reads.scene(ownerId, bookId, sceneId);
        if (reference != null && !Storyboards.REFERENCES.contains(reference)) {
            throw ApiException.unprocessable("novela_frame_reference_invalid", "Escolha folha ou retrato.");
        }
        String what = change == null ? "" : change.strip();
        if (!what.isEmpty() && scene.frameImageId() == null) {
            throw ApiException.unprocessable("novela_frame_missing", "Gere o quadro antes de pedir uma mudança nele.").withMessageKey("novela_frame_missing.1");
        }
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_frame_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
    }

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
                frameText(scene), novela.style(), chosen, what.isEmpty() ? null : scene.frameImageId(), what,
                world.approvedFor(bookId, scene), novela.kids());
        jdbc.sql("""
                        update novela.scenes set frame_image_id = :image, frame_approved_at = null,
                               frame_reference = :reference, updated_at = :now
                         where id = :id
                        """)
                .param("image", frame.imageId()).param("reference", chosen).param("now", now()).param("id", sceneId)
                .update();
        return reads.scene(ownerId, bookId, sceneId);
    }

    /** A descrição do quadro com a direção da cena: o plano (com a lente) e a luz que o autor escolheu. */
    static String frameText(Scene scene) {
        StringBuilder text = new StringBuilder(scene.description().strip());
        String shot = ScenePrompts.shotWords(scene.cameraShot());
        if (!shot.isEmpty()) {
            text.append(" Framing: ").append(shot).append('.');
        }
        if (scene.lighting() != null && !scene.lighting().isBlank()) {
            text.append(" Lighting: ").append(scene.lighting().strip()).append('.');
        }
        return text.toString();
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
        return requestVideo(ownerId, bookId, sceneId, change, false);
    }

    /**
     * Idem; com {@code edit}, ajusta o vídeo pronto em vez de gerar do quadro: o vídeo atual vai como referência e o
     * gerador muda só o que o autor pediu (como "o que mudar" da imagem). Pede a mudança e o vídeo pronto.
     */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId, String change, boolean edit) {
        return requestVideo(ownerId, bookId, sceneId, change, edit, null);
    }

    /**
     * Idem, na qualidade escolhida: {@code final} (padrão, a resolução configurada) ou {@code draft} (rascunho em
     * 480p: mais barato, para testar a cena antes do final).
     */
    public Scene requestVideo(UUID ownerId, UUID bookId, UUID sceneId, String change, boolean edit, String quality) {
        return request(ownerId, bookId, sceneId, change, edit, false, resolutionOf(quality));
    }

    /** A resolução da qualidade pedida: rascunho = 480p; final ou vazio = null (a do gerador). */
    static String resolutionOf(String quality) {
        if (quality == null || quality.isBlank() || "final".equals(quality)) {
            return null;
        }
        if ("draft".equals(quality)) {
            return DRAFT_RESOLUTION;
        }
        throw ApiException.unprocessable("novela_video_quality_invalid", "Qualidade inválida (rascunho ou final).");
    }

    /** A resolução do rascunho. */
    public static final String DRAFT_RESOLUTION = "480p";

    /**
     * Pede o vídeo de uma cena que estava esperando a anterior (continuidade, nos geradores que aceitam). Chamado pelo
     * {@link VideoJobs} quando a anterior termina.
     */
    Scene startWaiting(UUID ownerId, UUID bookId, UUID sceneId) {
        String resolution = jdbc.sql("select video_resolution from novela.scenes where id = :id").param("id", sceneId)
                .query(String.class).optional().orElse(null);
        return request(ownerId, bookId, sceneId, null, false, true, resolution);
    }

    /**
     * Marca a cena para esperar a anterior ficar pronta (continuidade, no episódio inteiro): fica na
     * fila sem pedido no fornecedor até o {@link VideoJobs} pedir.
     */
    void queueAfter(UUID sceneId, UUID afterSceneId, String resolution) {
        jdbc.sql("""
                        update novela.scenes set video_status = 'queued', video_status_url = null,
                               video_response_url = null, video_error = null, video_requested_at = :now,
                               video_after = :after, video_provider = :provider, video_resolution = :resolution,
                               updated_at = :now
                         where id = :id
                        """)
                .param("now", now()).param("after", afterSceneId).param("provider", PROVIDER)
                .param("resolution", resolution).param("id", sceneId).update();
    }

    /** A cena anterior do mesmo episódio: id, estado do vídeo, o vídeo e os cenários e objetos dela. */
    record Previous(UUID id, String videoState, String videoUrl, List<UUID> worldIds) {
    }

    java.util.Optional<Previous> previousOf(UUID sceneId) {
        return jdbc.sql("""
                        select p.id, p.video_status, p.video_url, p.world_ids
                          from novela.scenes s
                          join novela.scenes p on p.episode_id = s.episode_id and p.position < s.position
                         where s.id = :id
                         order by p.position desc limit 1
                        """)
                .param("id", sceneId)
                .query((rs, i) -> new Previous(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        uuids(rs.getArray(4))))
                .optional();
    }

    /**
     * A cena continua a anterior quando as duas estão no mesmo cenário (marcado no mundo da novela): sem cenário
     * marcado, ou em lugares diferentes, o vídeo anterior levaria o lugar errado.
     */
    boolean continues(UUID bookId, Scene scene, Previous previous) {
        UUID here = world.locationOf(bookId, scene.worldIds());
        return here != null && here.equals(world.locationOf(bookId, previous.worldIds()));
    }

    private static List<UUID> uuids(java.sql.Array array) throws java.sql.SQLException {
        if (array == null) {
            return List.of();
        }
        return java.util.Arrays.stream((Object[]) array.getArray())
                .map(v -> v instanceof UUID u ? u : UUID.fromString(v.toString())).toList();
    }

    private Scene request(UUID ownerId, UUID bookId, UUID sceneId, String change, boolean edit, boolean fromQueue,
                          String resolution) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        Scene scene = reads.scene(ownerId, bookId, sceneId);
        // Novela infantil: o pedido de mudança no rigor de quando há criança, com qualquer elenco
        String what = requireChange(change, edit,
                !novela.kids() && adultsOnly(reads.universeOf(ownerId, bookId), scene.characterIds()));
        boolean images = limits(ownerId).images();
        resolution = resolutionFor(ownerId, resolution);
        if (images && !scene.frameApproved()) {
            throw ApiException.unprocessable("novela_frame_not_approved",
                    "Aprove o quadro da cena antes do vídeo: é dele que o vídeo sai.");
        }
        if (!fromQueue && "queued".equals(scene.videoState())) {
            throw ApiException.conflict("novela_video_running", "O vídeo desta cena já está sendo feito.", Map.of());
        }
        String apiKey = keyFor(ownerId);
        if (video.outOfCredit(apiKey)) {
            throw apiKey == null ? VideoModel.noCredit() : VideoModel.noOwnCredit();
        }
        UUID universeId = reads.universeOf(ownerId, bookId);
        if (edit) {
            return submit(ownerId, bookId, sceneId, forAudience(withResolution(editShot(video, bookId, scene, what,
                    novela, universeId), resolution), novela), apiKey);
        }
        int seconds = secondsFor(ownerId, scene);
        if (!images) {
            // Grátis: vídeo direto do texto, com o elenco pela descrição da ficha (sem quadro nem folha)
            VideoModel.Shot text = new VideoModel.Shot(ScenePrompts.textPrompt(scene, what, novela.style(),
                    describedCast(ownerId, bookId, scene, novela), names(novela), seconds, voices(novela)), null,
                    List.of(), null, null, null, seconds);
            return submit(ownerId, bookId, sceneId, forAudience(withResolution(text, resolution), novela), apiKey);
        }
        String image = imageReference(universeId, scene.frameImageId())
                .orElseThrow(() -> ApiException.unprocessable("novela_frame_missing", "O quadro não está mais na galeria.").withMessageKey("novela_frame_missing.4"));
        // Continuidade: a cena anterior pronta, no mesmo cenário, vai como @Video1 (geradores que aceitam vídeo) ou,
        // nos de referência por imagem (Seedance), o último quadro dela vai como mais uma referência
        String previous = video.canContinue() ? previousVideo(bookId, scene) : null;
        String lastFrame = previous == null && video.usesReferences() ? previousFrame(bookId, scene) : null;
        VideoModel.Shot shot = video.usesReferences()
                ? shot(bookId, scene, what, image, novela, universeId, seconds, previous, lastFrame)
                : new VideoModel.Shot(ScenePrompts.motionPrompt(scene, what), image, List.of(), null, null, null,
                seconds);
        return submit(ownerId, bookId, sceneId, forAudience(withResolution(shot, resolution), novela), apiKey);
    }

    /** Novela infantil: o pedido do vídeo diz o público (no positivo, como no quadro). */
    static VideoModel.Shot forAudience(VideoModel.Shot shot, NovelaService.Novela novela) {
        if (!novela.kids()) {
            return shot;
        }
        return new VideoModel.Shot(shot.prompt() + " " + ScenePrompts.KIDS, shot.frame(), shot.references(),
                shot.apiKey(), shot.video(), shot.previous(), shot.seconds(), shot.resolution());
    }

    private static VideoModel.Shot withResolution(VideoModel.Shot shot, String resolution) {
        return new VideoModel.Shot(shot.prompt(), shot.frame(), shot.references(), shot.apiKey(), shot.video(),
                shot.previous(), shot.seconds(), resolution);
    }

    /** O gerador de vídeo guardado na cena (a coluna vem de quando havia dois). */
    static final String PROVIDER = "fal";

    /** A chave do pedido (null = a da casa). */
    String keyFor(UUID ownerId) {
        return keys.keyFor(ownerId).orElse(null);
    }

    /** O que mudar, no filtro mais rígido (o episódio inteiro pode ter qualquer pessoa). */
    String requireChange(String change, boolean edit) {
        return requireChange(change, edit, false);
    }

    /**
     * O que mudar: até 300 caracteres e sem palavras barradas; para ajustar o vídeo, obrigatório.
     *
     * @param adults só adultos na cena: a sensualidade passa; nudez, roupa íntima e sexo, nunca
     */
    String requireChange(String change, boolean edit, boolean adults) {
        String what = change == null ? "" : change.strip();
        if (what.length() > MAX_CHANGE) {
            throw ApiException.unprocessable("novela_video_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        if (edit && what.isEmpty()) {
            throw ApiException.unprocessable("novela_video_change_missing", "Diga o que mudar no vídeo.");
        }
        if (!what.isEmpty()) {
            storyboards.requireAllowedChange(what, adults);
        }
        return what;
    }

    /** O ajuste: o vídeo pronto da cena (nossos bytes, o bucket é fechado) e as folhas de quem aparece. */
    private VideoModel.Shot editShot(VideoModel video, UUID bookId, Scene scene, String change,
                                     NovelaService.Novela novela, UUID universeId) {
        if (!video.canEdit()) {
            throw ApiException.unprocessable("novela_video_edit_unavailable",
                    "O gerador de vídeo atual não ajusta um vídeo pronto. Refaça a partir do quadro.");
        }
        String current = jdbc.sql("select video_url from novela.scenes where id = :id and video_status = 'ready'")
                .param("id", scene.id()).query(String.class).optional()
                .orElseThrow(() -> ApiException.unprocessable("novela_video_edit_needs_video",
                        "A cena ainda não tem vídeo pronto para ajustar."));
        byte[] mp4 = videos.read(current).orElseThrow(() -> ApiException.unprocessable("novela_video_edit_needs_video",
                "A cena ainda não tem vídeo pronto para ajustar."));
        if (mp4.length > MAX_EDIT_BYTES) {
            throw ApiException.unprocessable("novela_video_edit_too_large",
                    "Este vídeo é grande demais para ajustar. Refaça a partir do quadro.");
        }
        List<Cast> cast = castOf(scene, novela, universeId);
        List<Place> places = placesOf(bookId, scene, universeId);
        String data = "data:video/mp4;base64," + Base64.getEncoder().encodeToString(mp4);
        return new VideoModel.Shot(ScenePrompts.editPrompt(change, cast, places), null,
                references(cast, places), null, data);
    }

    /** O vídeo pronto da cena anterior, se ela continua dela (mesmo cenário), como data URL; senão null. */
    private String previousVideo(UUID bookId, Scene scene) {
        Previous previous = previousOf(scene.id()).orElse(null);
        if (previous == null || !"ready".equals(previous.videoState()) || previous.videoUrl() == null
                || !continues(bookId, scene, previous)) {
            return null;
        }
        byte[] mp4 = videos.read(previous.videoUrl()).orElse(null);
        if (mp4 == null || mp4.length > MAX_EDIT_BYTES) {
            return null;
        }
        return "data:video/mp4;base64," + Base64.getEncoder().encodeToString(mp4);
    }

    /**
     * O último quadro da cena anterior, se ela continua desta (mesmo cenário) e está pronta, como data URL JPEG; senão
     * null. Sai do vídeo já guardado e conferido pela moderação.
     */
    private String previousFrame(UUID bookId, Scene scene) {
        Previous previous = previousOf(scene.id()).orElse(null);
        if (previous == null || !"ready".equals(previous.videoState()) || previous.videoUrl() == null
                || !continues(bookId, scene, previous)) {
            return null;
        }
        return videos.lastFrame(previous.videoUrl())
                .map(jpeg -> "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg)).orElse(null);
    }

    /**
     * O episódio inteiro pede as cenas em sequência no mesmo cenário (cada uma espera a anterior): o gerador aceita o
     * vídeo anterior, ou usa referências por imagem e o plano tem quadros (o último quadro vira referência). No
     * Grátis o vídeo sai do texto, sem referências: não adianta esperar.
     */
    boolean chainsScenes(UUID ownerId) {
        return video.canContinue() || (video.usesReferences() && limits(ownerId).images());
    }

    /** As vozes fixas da novela: a de cada personagem do elenco e a do narrador. */
    static ScenePrompts.Voices voices(NovelaService.Novela novela) {
        Map<UUID, String> byCharacter = new java.util.HashMap<>();
        for (NovelaService.CastMember member : novela.cast()) {
            if (member.voice() != null && !member.voice().isBlank()) {
                byCharacter.put(member.characterId(), member.voice());
            }
        }
        return new ScenePrompts.Voices(byCharacter, novela.narratorVoice());
    }

    /** O máximo de imagens num pedido ao Seedance (o quadro, as folhas e a continuidade). */
    static final int MAX_IMAGES = 9;

    private Scene submit(UUID ownerId, UUID bookId, UUID sceneId, VideoModel.Shot shot, String apiKey) {
        // O ajuste mantém a duração do vídeo atual; o resto usa a da cena
        int seconds = shot.video() != null ? video.seconds() : video.lengthOf(shot.seconds());
        // Créditos pré-pagos: reserva antes de pedir; cobra quando ficar pronto, devolve se falhar (VideoJobs)
        long price = apiKey == null ? walletPrice(ownerId, shot.resolution(), seconds, shot.video() != null) : 0;
        UUID hold = price > 0 ? wallet.reserve(ownerId, price, "novela_video", sceneId) : null;
        VideoModel.Job job;
        try {
            job = video.submit(new VideoModel.Shot(shot.prompt(), shot.frame(), shot.references(), apiKey,
                    shot.video(), shot.previous(), seconds, shot.resolution()));
        } catch (RuntimeException e) {
            if (hold != null) {
                wallet.release(hold);
            }
            throw e;
        }
        // Novela infantil: a moderação do vídeo pronto no rigor de quando há criança
        boolean adults = !novelas.get(ownerId, bookId).kids() && adultsOnly(reads.universeOf(ownerId, bookId),
                reads.scene(ownerId, bookId, sceneId).characterIds());
        jdbc.sql("""
                        update novela.scenes set video_status = 'queued', video_status_url = :status,
                               video_response_url = :response, video_error = null, video_requested_at = :now,
                               video_seconds = :seconds, video_own_key = :own, video_provider = :provider,
                               video_after = null, video_adults = :adults, video_hold_id = :hold,
                               video_resolution = :resolution, updated_at = :now
                         where id = :id
                        """)
                .param("adults", adults).param("hold", hold).param("resolution", shot.resolution())
                .param("status", job.statusUrl()).param("response", job.responseUrl()).param("now", now())
                .param("own", apiKey != null).param("provider", PROVIDER)
                .param("seconds", seconds).param("id", sceneId).update();
        log.info("Vídeo pedido para a cena {} ({} {}, {} s{})", sceneId, PROVIDER, video.model(), seconds,
                shot.video() != null ? ", ajuste do vídeo atual" : shot.previous() != null ? ", continuando a anterior" : "");
        return reads.scene(ownerId, bookId, sceneId);
    }

    /** Quem aparece na cena com a descrição da ficha (idade e traços), para o vídeo direto do texto. */
    private List<ScenePrompts.Described> describedCast(UUID ownerId, UUID bookId, Scene scene,
                                                        NovelaService.Novela novela) {
        Map<UUID, NovelaService.CastMember> members = castById(novela);
        Map<UUID, Universes.KnownEntity> known = reads.known(bookId, ownerId);
        List<ScenePrompts.Described> cast = new ArrayList<>();
        for (UUID id : scene.characterIds()) {
            NovelaService.CastMember member = members.get(id);
            if (member == null) {
                continue;
            }
            var brief = NovelaStudio.castMember(member, known);
            cast.add(new ScenePrompts.Described(member.name(), brief.apparentAge(), brief.look()));
        }
        return cast;
    }

    private static Map<UUID, String> names(NovelaService.Novela novela) {
        Map<UUID, String> names = new LinkedHashMap<>();
        novela.cast().forEach(m -> names.put(m.characterId(), m.name()));
        return names;
    }

    /** O pedido com referências: o quadro aprovado e a folha de cada personagem que aparece (ver ScenePrompts). */
    private VideoModel.Shot shot(UUID bookId, Scene scene, String change, String frame, NovelaService.Novela novela,
                                 UUID universeId, int seconds, String previous, String lastFrame) {
        Map<UUID, NovelaService.CastMember> members = castById(novela);
        List<Cast> cast = castOf(scene, novela, universeId);
        Map<UUID, String> names = new LinkedHashMap<>();
        members.forEach((id, member) -> names.put(id, member.name()));
        List<Place> places = placesOf(bookId, scene, universeId);
        List<String> refs = new ArrayList<>(references(cast, places));
        // O último quadro da anterior entra por último (o quadro é @Image1, as folhas vêm depois), se couber
        int continuity = 0;
        if (lastFrame != null && refs.size() + 2 <= MAX_IMAGES) {
            refs.add(lastFrame);
            continuity = refs.size() + 1;
            log.info("Cena {}: continua a anterior pelo último quadro (@Image{})", scene.id(), continuity);
        }
        return new VideoModel.Shot(ScenePrompts.referencePrompt(scene, change, novela.style(), cast, names, places,
                seconds, previous != null, voices(novela), continuity), frame, refs, null, null, previous, seconds);
    }

    /** As folhas aprovadas dos cenários e objetos da cena (o lugar primeiro), como referência do vídeo. */
    private List<Place> placesOf(UUID bookId, Scene scene, UUID universeId) {
        List<Place> places = new ArrayList<>();
        for (var item : world.approvedFor(bookId, scene)) {
            imageReference(universeId, item.imageId()).ifPresent(ref -> places.add(new Place(item.kind(), item.name(), ref)));
        }
        return places;
    }

    private static List<String> references(List<Cast> cast, List<Place> places) {
        List<String> refs = new ArrayList<>(cast.stream().map(Cast::reference).toList());
        places.forEach(p -> refs.add(p.reference()));
        return refs;
    }

    /**
     * Só adultos na cena: ao menos um personagem e todos com idade aparente na ficha que não seja criança nem
     * adolescente. Sem idade, ou sem ninguém identificado, conta como se pudesse haver menor (o mais rígido).
     */
    boolean adultsOnly(UUID universeId, List<UUID> characterIds) {
        if (universeId == null || characterIds == null || characterIds.isEmpty()) {
            return false;
        }
        Map<UUID, Universes.KnownEntity> entities = new java.util.HashMap<>();
        universes.entities(universeId).forEach(e -> entities.put(e.id(), e));
        return characterIds.stream().allMatch(id -> adult(entities.get(id)));
    }

    static boolean adult(Universes.KnownEntity character) {
        // Bebê, criança, adolescente ou sem idade na ficha: não é adulto (a mesma regra da imagem)
        return character != null && !CharacterAge.minor(character.appearance());
    }

    /** As folhas aprovadas de quem aparece na cena, como referência de rosto. */
    private List<Cast> castOf(Scene scene, NovelaService.Novela novela, UUID universeId) {
        Map<UUID, NovelaService.CastMember> members = castById(novela);
        List<Cast> cast = new ArrayList<>();
        for (UUID id : scene.characterIds()) {
            NovelaService.CastMember member = members.get(id);
            if (member == null || !member.approved() || member.sheetImageId() == null) {
                continue;
            }
            imageReference(universeId, member.sheetImageId()).ifPresent(ref -> cast.add(new Cast(member.name(), ref)));
        }
        return cast;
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
