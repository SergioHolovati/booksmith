package com.booksmith.assist.internal.illustration;

import com.booksmith.assist.api.CharacterSheets;
import com.booksmith.common.error.ApiException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
        return generate(ownerId, universeId, characterId, style, currentImageId, change, null, false);
    }

    @Override
    public Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId,
                          String change, UUID exampleImageId, boolean kids) {
        if (style == null || !STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        var request = new IllustrationService.Request(IllustrationService.SHEET, universeId, characterId, null, null,
                null, null, null, IllustrationPrompt.novelaArt(style), true, "vibrant", "rich", "white", null, false,
                null,
                null, null, null, null, null, exampleImageId == null ? null : List.of(exampleImageId),
                currentImageId, change);
        IllustrationService.Result result = illustrations.generate(ownerId, kids ? request.strictly() : request);
        return new Sheet(result.imageId(), result.url());
    }

    @Override
    public void requireAllowedChange(String change, boolean minor) {
        IllustrationService.checkChange(change, minor);
    }

    @Override
    public List<Sheet> faces(UUID ownerId, UUID universeId, UUID characterId, String style, boolean kids) {
        if (style == null || !STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        List<Future<IllustrationService.Result>> jobs = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int variant = 0; variant < FACES; variant++) {
                var request = new IllustrationService.Request(IllustrationService.PORTRAIT, universeId, characterId,
                        null, null, IllustrationService.FACE_FORMAT + variant, "face", "neutral",
                        IllustrationPrompt.novelaArt(style), true,
                        "vibrant", "rich", "white", null, false, null, null, null, null, null, null, null);
                var asked = kids ? request.strictly() : request;
                jobs.add(pool.submit(() -> illustrations.generate(ownerId, asked)));
            }
        }
        List<Sheet> faces = new ArrayList<>();
        RuntimeException first = null;
        for (Future<IllustrationService.Result> job : jobs) {
            try {
                IllustrationService.Result result = job.get();
                faces.add(new Sheet(result.imageId(), result.url()));
            } catch (ExecutionException e) {
                if (first == null) {
                    first = e.getCause() instanceof RuntimeException runtime ? runtime
                            : new IllegalStateException(e.getCause());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        if (faces.isEmpty() && first != null) {
            throw first;
        }
        return faces;
    }
}
