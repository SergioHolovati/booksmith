package com.booksmith.assist.api;

import java.util.UUID;

/**
 * Folha de referência do personagem (novela em vídeo): frente, três quartos, perfil, costas e três rostos, gerada
 * pelo ilustrador com IA a partir da ficha e do retrato. Conta na cota semanal de ilustrações do autor.
 */
public interface CharacterSheets {

    /** Os estilos da novela e o estilo de ilustração de cada um. */
    java.util.Set<String> STYLES = java.util.Set.of("anime", "realistic", "render3d", "watercolor", "comic");

    /**
     * Gera e guarda na galeria do universo.
     *
     * @param style um de {@link #STYLES}
     * @throws com.booksmith.common.error.ApiException os mesmos erros das ilustrações (cota, plano, moderação)
     */
    Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style);

    record Sheet(UUID imageId, String url) {
    }
}
