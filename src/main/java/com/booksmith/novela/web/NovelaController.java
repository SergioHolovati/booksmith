package com.booksmith.novela.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.novela.internal.NovelaService;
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

import java.util.UUID;

/** A novela do livro: estilo, elenco e folhas de referência (só o autor do livro). */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class NovelaController {

    private static final String BASE = "/books/{bookId}/novela";

    private final NovelaService novelas;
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

    @PutMapping(BASE + "/cast/{characterId}/approval")
    NovelaService.Novela approve(@PathVariable UUID bookId, @PathVariable UUID characterId,
                                 @RequestBody @Valid ApproveRequest request) {
        return novelas.approve(currentUser.id(), bookId, characterId, request.approved());
    }
}
