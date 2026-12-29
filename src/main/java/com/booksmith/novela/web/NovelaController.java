package com.booksmith.novela.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.novela.internal.NovelaFilms;
import com.booksmith.novela.internal.NovelaModel;
import com.booksmith.novela.internal.NovelaWorld;
import com.booksmith.novela.internal.NovelaOrganizer;
import com.booksmith.novela.internal.NovelaReads;
import com.booksmith.novela.internal.NovelaJobs;
import com.booksmith.novela.internal.NovelaService;
import com.booksmith.novela.internal.NovelaStudio;
import com.booksmith.novela.internal.SceneVideos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** A novela do livro: estilo, elenco e folhas de referência (só o autor do livro). */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class NovelaController {

    private static final String BASE = "/books/{bookId}/novela";

    private final NovelaService novelas;
    private final NovelaStudio studio;
    private final NovelaReads reads;
    private final SceneVideos sceneVideos;
    private final NovelaOrganizer organizer;
    private final NovelaFilms films;
    private final com.booksmith.novela.internal.EpisodeVideos episodeVideos;
    private final com.booksmith.novela.internal.VideoKeys keys;
    private final NovelaWorld world;
    private final NovelaJobs jobs;
    private final com.booksmith.novela.internal.NovelaTiers tiers;
    private final CurrentUser currentUser;

    /** As imagens em geração (e as que terminaram há pouco) e as que estão na revisão da equipe. */
    @GetMapping(BASE + "/jobs")
    NovelaJobs.Status jobs(@PathVariable UUID bookId) {
        return jobs.status(currentUser.id(), bookId);
    }

    record Access(boolean enabled) {
    }

    /** Se a conta vê a novela (o app esconde o botão quando não). */
    @GetMapping("/novela/access")
    Access access() {
        return new Access(novelas.available(currentUser.id()));
    }

    /**
     * O que o plano da conta libera na novela: roteiro preciso, imagens de referência, versões por cena, resolução e
     * duração máxima da cena (o app esconde rostos, folhas e quadros no plano sem imagens).
     */
    @GetMapping("/novela/plan")
    com.booksmith.billing.api.NovelaLimits plan() {
        novelas.requireAvailable(currentUser.id());
        return tiers.of(currentUser.id());
    }

    /** De onde sai o crédito do vídeo: a chave da fal.ai do autor ou o do Booksmith; e o saldo, se der para ler. */
    @GetMapping("/novela/video-key")
    com.booksmith.novela.internal.VideoKeys.Status videoKey() {
        novelas.requireAvailable(currentUser.id());
        return keys.status(currentUser.id());
    }

    record VideoKeyRequest(@NotBlank String key) {
    }

    @PutMapping("/novela/video-key")
    com.booksmith.novela.internal.VideoKeys.Status saveVideoKey(@RequestBody @Valid VideoKeyRequest request) {
        novelas.requireAvailable(currentUser.id());
        return keys.save(currentUser.id(), request.key());
    }

    @DeleteMapping("/novela/video-key")
    com.booksmith.novela.internal.VideoKeys.Status removeVideoKey() {
        novelas.requireAvailable(currentUser.id());
        return keys.remove(currentUser.id());
    }

    @GetMapping(BASE)
    NovelaService.Novela get(@PathVariable UUID bookId) {
        return novelas.get(currentUser.id(), bookId);
    }

    /** {@code style}: anime, realistic, render3d, watercolor ou comic. */
    /** {@code kids}: novela infantil; ausente = mantém. */
    record StyleRequest(@NotBlank String style, Boolean kids) {
    }

    @PutMapping(BASE)
    NovelaService.Novela setStyle(@PathVariable UUID bookId, @RequestBody @Valid StyleRequest request) {
        return novelas.setStyle(currentUser.id(), bookId, request.style(), request.kids());
    }

    /** Gera a folha de referência no estilo da novela (conta na cota semanal de ilustrações). */
    /** {@code change}: o que mudar na folha atual (vazio = gerar do zero). */
    record SheetRequest(String change) {
    }

    /** A folha de referência; o corpo é opcional. */
    @PostMapping(BASE + "/cast/{characterId}/sheet")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    NovelaJobs.Job sheet(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                                       @RequestBody(required = false) SheetRequest request) {
        UUID owner = currentUser.id();
        String change = request == null ? null : request.change();
        novelas.checkCast(owner, bookId, characterId, change);
        return jobs.start(owner, bookId, new NovelaJobs.Request(NovelaJobs.SHEET, characterId, change, null));
    }

    record ApproveRequest(@NotNull Boolean approved) {
    }

    /** Quatro opções de rosto do personagem (cada uma conta como 1 ilustração). */
    @PostMapping(BASE + "/cast/{characterId}/faces")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    NovelaJobs.Job faces(@PathVariable UUID bookId, @PathVariable UUID characterId) {
        UUID owner = currentUser.id();
        novelas.checkCast(owner, bookId, characterId, null);
        return jobs.start(owner, bookId, new NovelaJobs.Request(NovelaJobs.FACES, characterId, null, null));
    }

    record FaceRequest(@NotNull UUID imageId) {
    }

    /** O rosto escolhido vira a imagem de exemplo do personagem (não gasta cota). */
    @PutMapping(BASE + "/cast/{characterId}/face")
    NovelaService.Novela pickFace(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                  @RequestBody @Valid FaceRequest request) {
        return novelas.pickFace(currentUser.id(), bookId, characterId, request.imageId());
    }

    /** {@code dataUrl}: PNG, JPEG ou WebP em base64, até 5 MB (o app reduz a imagem antes de enviar). */
    record ExampleRequest(@NotNull String dataUrl) {
    }

    /** A imagem de exemplo do personagem: vai como referência nas próximas folhas (não gasta cota). */
    @PutMapping(BASE + "/cast/{characterId}/example")
    NovelaService.Novela setExample(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                    @RequestBody @Valid ExampleRequest request) {
        tiers.requireImages(currentUser.id());
        return novelas.setExample(currentUser.id(), bookId, characterId, request.dataUrl());
    }

    @DeleteMapping(BASE + "/cast/{characterId}/example")
    NovelaService.Novela removeExample(@PathVariable UUID bookId, @PathVariable UUID characterId) {
        return novelas.removeExample(currentUser.id(), bookId, characterId);
    }

    // ===== Roteiro, storyboard e vídeo =====

    @GetMapping(BASE + "/script")
    NovelaModel.Script script(@PathVariable UUID bookId) {
        return reads.script(currentUser.id(), bookId);
    }

    /**
     * {@code episodes}: de 1 a 10. Sem {@code chapterId}, reescreve o roteiro inteiro; com ele, só os episódios daquele
     * capítulo (gasta um uso de IA).
     */
    record ScriptRequest(Integer episodes, UUID chapterId, List<UUID> momentIds) {
    }

    /** Com {@code momentIds}, um episódio por momento escolhido; senão, {@code episodes} do livro ou do capítulo. */
    @PostMapping(BASE + "/script")
    NovelaModel.Script writeScript(@PathVariable UUID bookId, @RequestBody ScriptRequest request) {
        if (request.momentIds() != null && !request.momentIds().isEmpty()) {
            return studio.writeFromMoments(currentUser.id(), bookId, request.momentIds());
        }
        if (request.episodes() == null) {
            throw com.booksmith.common.error.ApiException.unprocessable("novela_script_invalid",
                    "Diga quantos episódios ou escolha os momentos.").withMessageKey("novela_script_invalid.1");
        }
        return studio.writeScript(currentUser.id(), bookId, request.episodes(), request.chapterId());
    }

    /** {@code chapterId}: só este capítulo; null = o livro inteiro. */
    record MomentsRequest(UUID chapterId) {
    }

    /** A IA separa os momentos que rendem cena (gasta um uso de IA). */
    @PostMapping(BASE + "/moments")
    NovelaModel.Script moments(@PathVariable UUID bookId, @RequestBody(required = false) MomentsRequest request) {
        return studio.findMoments(currentUser.id(), bookId, request == null ? null : request.chapterId());
    }

    /** {@code sceneIds}: as cenas prontas, na ordem do filme (de 1 a 12). */
    record FilmRequest(String title, @NotNull List<UUID> sceneIds) {
    }

    /** Monta o filme em segundo plano (202): consulte o roteiro até ele ficar pronto. */
    @PostMapping(BASE + "/films")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    NovelaModel.Film film(@PathVariable UUID bookId, @RequestBody @Valid FilmRequest request) {
        return films.createFilm(currentUser.id(), bookId, request.title(), request.sceneIds());
    }

    @DeleteMapping(BASE + "/films/{filmId}")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void deleteFilm(@PathVariable UUID bookId, @PathVariable UUID filmId) {
        films.deleteFilm(currentUser.id(), bookId, filmId);
    }

    /** {@code speakerId}: quem diz a narração (null = o narrador); {@code voice}: o tipo de voz. */
    record SceneRequest(String description, String narration, List<UUID> characterIds, UUID speakerId, String voice,
                        List<NovelaModel.Line> lines) {
    }

    /** Com {@code lines}, as falas em ordem; sem, a narração única (com quem fala e a voz). */
    @PutMapping(BASE + "/scenes/{sceneId}")
    NovelaModel.Scene editScene(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                 @RequestBody SceneRequest request) {
        if (request.lines() != null) {
            return studio.editScene(currentUser.id(), bookId, sceneId, request.description(), request.characterIds(),
                    request.lines());
        }
        return studio.editScene(currentUser.id(), bookId, sceneId, request.description(), request.narration(),
                request.characterIds(), request.speakerId(), request.voice());
    }

    record NewScene(String description, List<UUID> characterIds, List<NovelaModel.Line> lines) {
    }

    /** Uma cena escrita à mão, no fim do episódio. */
    @PostMapping(BASE + "/episodes/{episodeId}/scenes")
    NovelaModel.Script addScene(@PathVariable UUID bookId, @PathVariable UUID episodeId,
                                 @RequestBody NewScene request) {
        return studio.addScene(currentUser.id(), bookId, episodeId, request.description(), request.characterIds(),
                request.lines());
    }

    record NewEpisode(String title) {
    }

    /** Um episódio vazio, no fim do roteiro. */
    @PostMapping(BASE + "/episodes")
    NovelaModel.Script addEpisode(@PathVariable UUID bookId, @RequestBody NewEpisode request) {
        return studio.addEpisode(currentUser.id(), bookId, request.title());
    }

    /** Apaga o roteiro inteiro. */
    @DeleteMapping(BASE + "/script")
    NovelaModel.Script deleteScript(@PathVariable UUID bookId) {
        return organizer.deleteScript(currentUser.id(), bookId);
    }

    /** Limpa os momentos sugeridos. */
    @DeleteMapping(BASE + "/moments")
    NovelaModel.Script clearMoments(@PathVariable UUID bookId) {
        return studio.clearMoments(currentUser.id(), bookId);
    }

    /**
     * {@code reference}: {@code sheets} ou {@code portraits} (null = a da cena); {@code change}: o que mudar no quadro
     * atual (vazio = gerar do zero).
     */
    record FrameRequest(String reference, String change) {
    }

    /** O quadro do storyboard (conta como ilustração). O corpo é opcional. */
    @PostMapping(BASE + "/scenes/{sceneId}/frame")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    NovelaJobs.Job frame(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                                       @RequestBody(required = false) FrameRequest request) {
        UUID owner = currentUser.id();
        String reference = request == null ? null : request.reference();
        String change = request == null ? null : request.change();
        sceneVideos.checkFrame(owner, bookId, sceneId, reference, change);
        return jobs.start(owner, bookId, new NovelaJobs.Request(NovelaJobs.FRAME, sceneId, change, reference));
    }

    @PutMapping(BASE + "/scenes/{sceneId}/frame/approval")
    NovelaModel.Scene approveFrame(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                    @RequestBody @Valid ApproveRequest request) {
        return sceneVideos.approveFrame(currentUser.id(), bookId, sceneId, request.approved());
    }

    /** Pede o vídeo da cena a partir do quadro aprovado; fica pronto em alguns minutos (consulte o roteiro). */
    /** {@code change}: ao refazer, o que mudar no movimento. */
    /** {@code edit}: ajusta o vídeo pronto (o atual vai como referência e muda só o {@code change}). */
    /** {@code quality}: {@code final} (padrão) ou {@code draft} (rascunho em 480p, mais barato). */
    record VideoRequest(String change, Boolean edit, String quality) {
    }

    @PostMapping(BASE + "/scenes/{sceneId}/video")
    NovelaModel.Scene video(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                             @RequestBody(required = false) VideoRequest request) {
        return sceneVideos.requestVideo(currentUser.id(), bookId, sceneId, request == null ? null : request.change(),
                request != null && Boolean.TRUE.equals(request.edit()), request == null ? null : request.quality());
    }

    /** {@code scenes}: quantas cenas sem vídeo o autor viu na confirmação do custo. */
    /** {@code change}: refaz o episódio inteiro ajustando o vídeo pronto de cada cena com esta mudança. */
    record EpisodeVideoRequest(@NotNull Integer scenes, String change, String quality) {
    }

    /**
     * O episódio inteiro: pede o vídeo de todas as cenas que faltam (quadros aprovados) e monta o filme sozinho quando
     * a última ficar pronta. Recusa (409) se o número de cenas mudou desde a confirmação.
     */
    @PostMapping(BASE + "/episodes/{episodeId}/video")
    NovelaModel.Script episodeVideo(@PathVariable UUID bookId, @PathVariable UUID episodeId,
                                    @RequestBody @Valid EpisodeVideoRequest request) {
        return episodeVideos.requestEpisode(currentUser.id(), bookId, episodeId, request.scenes(), request.change(),
                request.quality());
    }

    /** Desiste do filme automático do episódio (os vídeos pedidos continuam). */
    @DeleteMapping(BASE + "/episodes/{episodeId}/video")
    NovelaModel.Script cancelEpisodeFilm(@PathVariable UUID bookId, @PathVariable UUID episodeId) {
        return episodeVideos.cancelFilm(currentUser.id(), bookId, episodeId);
    }

    /** {@code position}: 1 = o primeiro. */
    record MoveRequest(@NotNull Integer position) {
    }

    @DeleteMapping(BASE + "/episodes/{episodeId}")
    NovelaModel.Script deleteEpisode(@PathVariable UUID bookId, @PathVariable UUID episodeId) {
        return organizer.deleteEpisode(currentUser.id(), bookId, episodeId);
    }

    @PutMapping(BASE + "/episodes/{episodeId}/position")
    NovelaModel.Script moveEpisode(@PathVariable UUID bookId, @PathVariable UUID episodeId,
                                    @RequestBody @Valid MoveRequest request) {
        return organizer.moveEpisode(currentUser.id(), bookId, episodeId, request.position());
    }

    @DeleteMapping(BASE + "/scenes/{sceneId}")
    NovelaModel.Script deleteScene(@PathVariable UUID bookId, @PathVariable UUID sceneId) {
        return organizer.deleteScene(currentUser.id(), bookId, sceneId);
    }

    @PutMapping(BASE + "/scenes/{sceneId}/position")
    NovelaModel.Script moveScene(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                  @RequestBody @Valid MoveRequest request) {
        return organizer.moveScene(currentUser.id(), bookId, sceneId, request.position());
    }

    /** {@code voice}: a voz fixa do personagem em até 80 caracteres; vazio = sem voz fixa. */
    record VoiceRequest(String voice) {
    }

    @PutMapping(BASE + "/cast/{characterId}/voice")
    NovelaService.Novela voice(@PathVariable UUID bookId, @PathVariable UUID characterId,
                               @RequestBody VoiceRequest request) {
        return novelas.setVoice(currentUser.id(), bookId, characterId, request.voice());
    }

    /**
     * {@code narratorVoice}: a voz do narrador em até 80 caracteres (vazio = a padrão); {@code filmFinish}: o
     * acabamento de cinema no filme montado (ausente = mantém).
     */
    record NovelaDirectionRequest(String narratorVoice, Boolean filmFinish) {
    }

    @PutMapping(BASE + "/direction")
    NovelaService.Novela novelaDirection(@PathVariable UUID bookId, @RequestBody NovelaDirectionRequest request) {
        return novelas.setDirection(currentUser.id(), bookId, request.narratorVoice(), request.filmFinish());
    }

    @PutMapping(BASE + "/cast/{characterId}/approval")
    NovelaService.Novela approve(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                 @RequestBody @Valid ApproveRequest request) {
        return novelas.approve(currentUser.id(), bookId, characterId, request.approved());
    }

    // O mundo da novela: cenários e objetos com folha aprovada, marcados nas cenas

    @GetMapping(BASE + "/world")
    List<NovelaWorld.Item> world(@PathVariable UUID bookId) {
        return world.list(currentUser.id(), bookId);
    }

    /** {@code kind}: {@code location} (cenário) ou {@code prop} (objeto). */
    record WorldRequest(String kind, String name, String description) {
    }

    @PostMapping(BASE + "/world")
    List<NovelaWorld.Item> createWorldItem(@PathVariable UUID bookId, @RequestBody WorldRequest request) {
        return world.create(currentUser.id(), bookId, request.kind(), request.name(), request.description());
    }

    @PutMapping(BASE + "/world/{itemId}")
    List<NovelaWorld.Item> updateWorldItem(@PathVariable UUID bookId, @PathVariable UUID itemId,
                                           @RequestBody WorldRequest request) {
        return world.update(currentUser.id(), bookId, itemId, request.name(), request.description());
    }

    @DeleteMapping(BASE + "/world/{itemId}")
    List<NovelaWorld.Item> deleteWorldItem(@PathVariable UUID bookId, @PathVariable UUID itemId) {
        return world.delete(currentUser.id(), bookId, itemId);
    }

    /** A IA separa os cenários e objetos do roteiro e marca as cenas (gasta um uso de IA). */
    @PostMapping(BASE + "/world/suggest")
    List<NovelaWorld.Item> suggestWorld(@PathVariable UUID bookId) {
        return world.suggest(currentUser.id(), bookId);
    }

    @PostMapping(BASE + "/world/{itemId}/sheet")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    NovelaJobs.Job worldSheet(@PathVariable UUID bookId, @PathVariable UUID itemId,
                                                            @RequestBody(required = false) SheetRequest request) {
        UUID owner = currentUser.id();
        String change = request == null ? null : request.change();
        world.checkSheet(owner, bookId, itemId, change);
        return jobs.start(owner, bookId, new NovelaJobs.Request(NovelaJobs.WORLD, itemId, change, null));
    }

    @PutMapping(BASE + "/world/{itemId}/approval")
    NovelaWorld.Item approveWorldItem(@PathVariable UUID bookId, @PathVariable UUID itemId,
                                      @RequestBody @Valid ApproveRequest request) {
        return world.approve(currentUser.id(), bookId, itemId, request.approved());
    }

    @PutMapping(BASE + "/world/{itemId}/example")
    NovelaWorld.Item worldExample(@PathVariable UUID bookId, @PathVariable UUID itemId,
                                  @RequestBody @Valid ExampleRequest request) {
        tiers.requireImages(currentUser.id());
        return world.setExample(currentUser.id(), bookId, itemId, request.dataUrl());
    }

    @DeleteMapping(BASE + "/world/{itemId}/example")
    NovelaWorld.Item removeWorldExample(@PathVariable UUID bookId, @PathVariable UUID itemId) {
        return world.removeExample(currentUser.id(), bookId, itemId);
    }

    /** A direção da cena: {@code cameraShot} e {@code cameraMove} da lista; {@code lighting} em até 120 caracteres. */
    /** {@code seconds}: a duração da cena (5, 10 ou 15); null = a do gerador. */
    record DirectionRequest(String cameraShot, String cameraMove, String lighting, Integer seconds) {
    }

    record ScreenplayRequest(String screenplay) {
    }

    /** O autor ajusta o roteiro do episódio (etapa 1). */
    @PutMapping(BASE + "/episodes/{episodeId}/screenplay")
    NovelaModel.Script screenplay(@PathVariable UUID bookId, @PathVariable UUID episodeId,
                                  @RequestBody ScreenplayRequest request) {
        return studio.editScreenplay(currentUser.id(), bookId, episodeId, request.screenplay());
    }

    /** As cenas do episódio a partir do roteiro dele (etapa 2); troca as que havia. Gasta um uso de IA. */
    @PostMapping(BASE + "/episodes/{episodeId}/scenes/write")
    NovelaModel.Script writeScenes(@PathVariable UUID bookId, @PathVariable UUID episodeId) {
        return studio.writeScenes(currentUser.id(), bookId, episodeId);
    }

    @PutMapping(BASE + "/scenes/{sceneId}/direction")
    NovelaModel.Scene direction(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                @RequestBody DirectionRequest request) {
        tiers.requireSeconds(currentUser.id(), request.seconds());
        return studio.direct(currentUser.id(), bookId, sceneId, request.cameraShot(), request.cameraMove(),
                request.lighting(), request.seconds());
    }

    record SceneWorldRequest(@NotNull List<UUID> itemIds) {
    }

    /** Os cenários e objetos da cena: um cenário e até dois objetos. */
    @PutMapping(BASE + "/scenes/{sceneId}/world")
    NovelaModel.Scene sceneWorld(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                 @RequestBody @Valid SceneWorldRequest request) {
        return world.setSceneWorld(currentUser.id(), bookId, sceneId, request.itemIds());
    }
}
