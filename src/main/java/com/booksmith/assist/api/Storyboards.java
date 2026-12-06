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
     * Idem, com as folhas aprovadas dos cenários e objetos que aparecem na cena (depois das pessoas, até o limite de
     * referências do gerador).
     */
    default Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds,
                        String description, String style, String reference, UUID editImageId, String change,
                        List<World> world) {
        return frame(ownerId, universeId, characterIds, sheetImageIds, description, style, reference, editImageId,
                change, world, false);
    }

    /** @param kids novela infantil: o pedido de mudança e o filtro do gerador no mais rígido */
    Frame frame(UUID ownerId, UUID universeId, List<UUID> characterIds, List<UUID> sheetImageIds, String description,
                String style, String reference, UUID editImageId, String change, List<World> world, boolean kids);

    /**
     * A folha de um cenário ({@code location}) ou objeto ({@code prop}) da novela, vista de vários lados e sem gente.
     * Conta como ilustração.
     *
     * @param currentImageId a folha atual, para ajustar com {@code change}; pode ser null
     * @param exampleImageId a imagem de exemplo do autor (galeria do universo); pode ser null
     * @throws com.booksmith.common.error.ApiException 422 {@code novela_world_blocked} (palavras barradas) e os
     *                                                 mesmos erros das ilustrações
     */
    default Frame worldSheet(UUID ownerId, UUID universeId, String kind, String name, String description,
                             String style, UUID currentImageId, String change, UUID exampleImageId) {
        return worldSheet(ownerId, universeId, kind, name, description, style, currentImageId, change,
                exampleImageId, false);
    }

    /** @param kids novela infantil: o filtro do gerador no mais rígido */
    Frame worldSheet(UUID ownerId, UUID universeId, String kind, String name, String description, String style,
                     UUID currentImageId, String change, UUID exampleImageId, boolean kids);

    /** Uma folha aprovada de cenário ou objeto, com o tipo e o nome (para o pedido dizer qual é qual). */
    record World(UUID imageId, String kind, String name) {
    }

    /**
     * Confere o pedido de mudança de um vídeo da novela com as mesmas palavras barradas da ilustração, no filtro mais
     * rígido (pornografia e sensualidade).
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code novela_video_change_blocked}
     */
    void requireAllowedChange(String change);

    /**
     * Idem, sabendo quem aparece: só adultos na cena ({@code adults}) liberam a sensualidade; nudez, roupa íntima e
     * sexo continuam barrados.
     */
    default void requireAllowedChange(String change, boolean adults) {
        requireAllowedChange(change);
    }

    /**
     * Confere o nome e a descrição de um cenário ou objeto da novela (sem gente): só a pornografia é barrada.
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code novela_world_blocked}
     */
    void requireAllowedWorld(String text);

    /** As referências do quadro. */
    java.util.Set<String> REFERENCES = java.util.Set.of("sheets", "portraits");

    record Frame(UUID imageId, String url) {
    }
}
