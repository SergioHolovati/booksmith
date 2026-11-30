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
    public Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds,
                       String description, String style) {
        if (style == null || !CharacterSheets.STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        var request = new IllustrationService.Request(IllustrationService.FRAME, universeId, null, characterIds,
                description, null, null, null, style, true, "vibrant", "rich", "scene", null, false, null,
                null, null, null, null, null, sheetImageIds);
        IllustrationService.Result result = illustrations.generate(ownerId, request);
        return new Frame(result.imageId(), result.url());
    }
}
