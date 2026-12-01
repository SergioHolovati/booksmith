package com.booksmith.assist.internal.illustration;

import com.booksmith.assist.api.CharacterSheets;
import com.booksmith.common.error.ApiException;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** A folha de referência pelo mesmo caminho das outras ilustrações (cota, fila, moderação, galeria). */
@Service
class CharacterSheetService implements CharacterSheets {

    private final IllustrationService illustrations;

    CharacterSheetService(IllustrationService illustrations) {
        this.illustrations = illustrations;
    }

    @Override
    public Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style) {
        return generate(ownerId, universeId, characterId, style, null, null);
    }

    @Override
    public Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId,
                          String change) {
        return generate(ownerId, universeId, characterId, style, currentImageId, change, null);
    }

    @Override
    public Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId,
                          String change, UUID exampleImageId) {
        if (style == null || !STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        var request = new IllustrationService.Request(IllustrationService.SHEET, universeId, characterId, null, null,
                null, null, null, style, true, "vibrant", "rich", "white", null, false, null,
                null, null, null, null, null, exampleImageId == null ? null : java.util.List.of(exampleImageId),
                currentImageId, change);
        IllustrationService.Result result = illustrations.generate(ownerId, request);
        return new Sheet(result.imageId(), result.url());
    }
}
