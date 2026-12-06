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

    /**
     * Ajusta a folha atual: ela vai como referência e só muda o que o autor pediu (o resto fica igual). Sem o que
     * mudar, gera do zero.
     *
     * @param currentImageId a folha atual; pode ser null
     * @param change         o que mudar (até 300 caracteres)
     */
    Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId, String change);

    /**
     * Como acima, com a imagem de exemplo do autor (galeria do universo) como referência do visual.
     *
     * @param exampleImageId a imagem de exemplo; pode ser null
     */
    default Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId,
                           String change, UUID exampleImageId) {
        return generate(ownerId, universeId, characterId, style, currentImageId, change, exampleImageId, false);
    }

    /** @param kids novela infantil: o filtro do gerador no mais rígido, com qualquer idade */
    Sheet generate(UUID ownerId, UUID universeId, UUID characterId, String style, UUID currentImageId, String change,
                   UUID exampleImageId, boolean kids);

    /**
     * Confere o que mudar na folha antes de pôr na fila (as mesmas regras de quando gera).
     *
     * @param minor criança, adolescente ou sem idade na ficha: a sensualidade também é barrada
     * @throws com.booksmith.common.error.ApiException 422 {@code illustration_change_invalid} ou
     *                                                 {@code illustration_change_blocked}
     */
    default void requireAllowedChange(String change, boolean minor) {
    }

    /** Quantas opções de rosto saem de uma vez. */
    int FACES = 4;

    /**
     * Opções de rosto do personagem (foto de teste de elenco), geradas juntas: cada uma conta como 1 ilustração. As que
     * falharem (moderação, gerador) ficam de fora; sem nenhuma, o erro da primeira.
     *
     * @param style um de {@link #STYLES}
     */
    default java.util.List<Sheet> faces(UUID ownerId, UUID universeId, UUID characterId, String style) {
        return faces(ownerId, universeId, characterId, style, false);
    }

    /** @param kids novela infantil: o filtro do gerador no mais rígido */
    java.util.List<Sheet> faces(UUID ownerId, UUID universeId, UUID characterId, String style, boolean kids);

    record Sheet(UUID imageId, String url) {
    }
}
