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
     * @param reference     {@code sheets} (as folhas) ou {@code portraits} (o retrato de cada personagem; sem
     *                      retrato, as folhas)
     * @param editImageId   o quadro atual, para ajustar em vez de gerar do zero (com {@code change}); pode ser null
     * @param change        o que mudar no quadro atual (até 300 caracteres); vazio = gerar do zero
     * @throws com.booksmith.common.error.ApiException os mesmos erros das ilustrações (cota, moderação)
     */
    Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds, String description,
                String style, String reference, UUID editImageId, String change);

    /**
     * Confere o pedido de mudança de um vídeo da novela com as mesmas palavras barradas da ilustração (nudez, roupa
     * íntima, sensualidade): vídeo gerado tem zero sexualização.
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code novela_video_change_blocked}
     */
    void requireAllowedChange(String change);

    /** As referências do quadro. */
    java.util.Set<String> REFERENCES = java.util.Set.of("sheets", "portraits");

    record Frame(UUID imageId, String url) {
    }
}
