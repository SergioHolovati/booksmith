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
        if (TraitCheck.blocked(change)) {
            throw ApiException.unprocessable("novela_video_change_blocked",
                    "O pedido de mudança tem palavras que o vídeo não aceita (nudez, roupa íntima, sensualidade). "
                            + "Reescreva o que mudar.");
        }
    }

    @Override
    public Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds,
                       String description, String style, String reference, UUID editImageId, String change) {
        if (style == null || !CharacterSheets.STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        String what = change == null ? "" : change.strip();
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_frame_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        boolean edit = editImageId != null && !what.isEmpty();
        var request = new IllustrationService.Request(IllustrationService.FRAME, universeId, null, characterIds,
                description, "portraits".equals(reference) ? "portraits" : "sheets", null, null, style, true,
                "vibrant", "rich", "scene", null, false, null, null, null, null, null, null,
                sheetImageIds, edit ? editImageId : null, edit ? what : null);
        IllustrationService.Result result = illustrations.generate(ownerId, request);
        return new Frame(result.imageId(), result.url());
    }
}
