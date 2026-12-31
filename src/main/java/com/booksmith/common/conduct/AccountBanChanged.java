package com.booksmith.common.conduct;

import java.util.UUID;

/**
 * A conta foi banida ou desbanida (evento do Spring, publicado pela identidade). Banida: a Estante tira as obras da
 * vitrine e a cobrança encerra a assinatura. Desbanida: as obras voltam. Nada é apagado.
 */
public record AccountBanChanged(UUID userId, boolean banned) {
}
