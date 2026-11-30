package com.booksmith.assist.api;

import java.util.List;
import java.util.UUID;

/**
 * O quadro de storyboard de uma cena da novela: uma imagem vertical, no estilo da novela, com as folhas de referência
 * aprovadas do elenco. O autor aprova o quadro antes de virar vídeo (a imagem custa centavos; o vídeo, reais).
 */
public interface Storyboards {

    /**
     * @param sheetImageIds as folhas de referência aprovadas de quem aparece (referência de rosto e roupa)
     * @throws com.booksmith.common.error.ApiException os mesmos erros das ilustrações (cota, moderação)
     */
    Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds, String description,
                String style);

    record Frame(UUID imageId, String url) {
    }
}
