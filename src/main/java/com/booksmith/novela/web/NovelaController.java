package com.booksmith.novela.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.novela.internal.NovelaService;
import com.booksmith.novela.internal.NovelaStudio;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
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
    private final CurrentUser currentUser;

    record Access(boolean enabled) {
    }

    /** Se a conta vê a novela (o app esconde o botão quando não). */
    @GetMapping("/novela/access")
    Access access() {
        return new Access(novelas.available(currentUser.id()));
    }

    @GetMapping(BASE)
    NovelaService.Novela get(@PathVariable UUID bookId) {
        return novelas.get(currentUser.id(), bookId);
    }

    /** {@code style}: anime, realistic, render3d, watercolor ou comic. */
    record StyleRequest(@NotBlank String style) {
    }

    @PutMapping(BASE)
    NovelaService.Novela setStyle(@PathVariable UUID bookId, @RequestBody @Valid StyleRequest request) {
        return novelas.setStyle(currentUser.id(), bookId, request.style());
    }

    /** Gera a folha de referência no estilo da novela (conta na cota semanal de ilustrações). */
    @PostMapping(BASE + "/cast/{characterId}/sheet")
    NovelaService.CastMember sheet(@PathVariable UUID bookId, @PathVariable UUID characterId) {
        return novelas.generateSheet(currentUser.id(), bookId, characterId);
    }

    record ApproveRequest(@NotNull Boolean approved) {
    }

    // ===== Roteiro, storyboard e vídeo =====

    @GetMapping(BASE + "/script")
    NovelaStudio.Script script(@PathVariable UUID bookId) {
        return studio.script(currentUser.id(), bookId);
    }

    /** {@code episodes}: de 1 a 10. Reescreve o roteiro inteiro (gasta um uso de IA). */
    record ScriptRequest(@NotNull Integer episodes) {
    }

    @PostMapping(BASE + "/script")
    NovelaStudio.Script writeScript(@PathVariable UUID bookId, @RequestBody @Valid ScriptRequest request) {
        return studio.writeScript(currentUser.id(), bookId, request.episodes());
    }

    record SceneRequest(String description, String narration, List<UUID> characterIds) {
    }

    @PutMapping(BASE + "/scenes/{sceneId}")
    NovelaStudio.Scene editScene(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                 @RequestBody SceneRequest request) {
        return studio.editScene(currentUser.id(), bookId, sceneId, request.description(), request.narration(),
                request.characterIds());
    }

    /** O quadro do storyboard (conta como ilustração). */
    @PostMapping(BASE + "/scenes/{sceneId}/frame")
    NovelaStudio.Scene frame(@PathVariable UUID bookId, @PathVariable UUID sceneId) {
        return studio.frame(currentUser.id(), bookId, sceneId);
    }

    @PutMapping(BASE + "/scenes/{sceneId}/frame/approval")
    NovelaStudio.Scene approveFrame(@PathVariable UUID bookId, @PathVariable UUID sceneId,
                                    @RequestBody @Valid ApproveRequest request) {
        return studio.approveFrame(currentUser.id(), bookId, sceneId, request.approved());
    }

    /** Pede o vídeo da cena a partir do quadro aprovado; fica pronto em alguns minutos (consulte o roteiro). */
    @PostMapping(BASE + "/scenes/{sceneId}/video")
    NovelaStudio.Scene video(@PathVariable UUID bookId, @PathVariable UUID sceneId) {
        return studio.requestVideo(currentUser.id(), bookId, sceneId);
    }

    @PutMapping(BASE + "/cast/{characterId}/approval")
    NovelaService.Novela approve(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                 @RequestBody @Valid ApproveRequest request) {
        return novelas.approve(currentUser.id(), bookId, characterId, request.approved());
    }
}
