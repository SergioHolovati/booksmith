package com.booksmith.assist.internal.illustration;

import com.booksmith.assist.api.CharacterSheets;
import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** O quadro pelo mesmo caminho das outras ilustrações (cota, fila, moderação, galeria). */
@Service
class StoryboardService implements Storyboards {

    private final IllustrationService illustrations;

    StoryboardService(IllustrationService illustrations) {
        this.illustrations = illustrations;
    }

    @Override
    public void requireAllowedChange(String change) {
        requireAllowedChange(change, false);
    }

    @Override
    public void requireAllowedChange(String change, boolean adults) {
        if (TraitCheck.blocked(change, !adults)) {
            throw ApiException.unprocessable("novela_video_change_blocked",
                    "O pedido de mudança tem palavras que o vídeo não aceita (nudez, roupa íntima, sensualidade). "
                            + "Reescreva o que mudar.");
        }
    }

    @Override
    public Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds,
                       String description, String style, String reference, UUID editImageId, String change) {
        return frame(ownerId, universeId, characterIds, sheetImageIds, description, style, reference, editImageId,
                change, List.of());
    }

    @Override
    public void requireAllowedWorld(String text) {
        if (TraitCheck.blocked(text, false)) {
            throw worldBlocked();
        }
    }

    private static ApiException worldBlocked() {
        return ApiException.unprocessable("novela_world_blocked",
                "A descrição tem palavras que a novela não aceita (nudez, roupa íntima, sexo). Reescreva.");
    }

    @Override
    public Frame worldSheet(UUID ownerId, UUID universeId, String kind, String name, String description, String style,
                            UUID currentImageId, String change, UUID exampleImageId, boolean kids) {
        if (style == null || !CharacterSheets.STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        if (TraitCheck.blocked(name, false) || TraitCheck.blocked(description, false)
                || TraitCheck.blocked(change, false)) {
            throw worldBlocked();
        }
        String what = change == null ? "" : change.strip();
        boolean edit = currentImageId != null && !what.isEmpty();
        var request = new IllustrationService.Request(IllustrationService.WORLD, universeId, null, null, description,
                "prop".equals(kind) ? "prop" : "location", null, null, IllustrationPrompt.novelaArt(style), true,
                "vibrant", "rich", null, null,
                false, null, null, null, null, null, name, exampleImageId == null ? null : List.of(exampleImageId),
                edit ? currentImageId : null, edit ? what : null);
        IllustrationService.Result result = illustrations.generate(ownerId, kids ? request.strictly() : request);
        return new Frame(result.imageId(), result.url());
    }

    @Override
    public Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds,
                       String description, String style, String reference, UUID editImageId, String change,
                       List<World> world, boolean kids) {
        if (style == null || !CharacterSheets.STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        String what = change == null ? "" : change.strip();
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_frame_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        boolean edit = editImageId != null && !what.isEmpty();
        var request = new IllustrationService.Request(IllustrationService.FRAME, universeId, null, characterIds,
                description, "portraits".equals(reference) ? "portraits" : "sheets", null, null,
                IllustrationPrompt.novelaArt(style), true,
                "vibrant", "rich", "scene", null, false, null, null, null, null, null, null,
                sheetImageIds, edit ? editImageId : null, edit ? what : null,
                world == null ? List.of() : world.stream()
                        .map(w -> new IllustrationService.WorldRef(w.imageId(), w.kind(), w.name())).toList());
        IllustrationService.Result result = illustrations.generate(ownerId, kids ? request.strictly() : request);
        return new Frame(result.imageId(), result.url());
    }
}
