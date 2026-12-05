package com.booksmith.billing.api;

import java.util.UUID;

/**
 * Os créditos pré-pagos da conta (05/12/2026). O crédito é uma unidade de uso do serviço, comprada em pacotes; não é
 * dinheiro e não tem valor em reais para o cliente. Nunca fica negativo: quem usa algo pago reserva os créditos antes
 * ({@link #reserve}), usa quando deu certo ({@link #capture}) e devolve quando falhou ou foi recusado ({@link #release}).
 */
public interface Wallet {

    /** Os créditos estão ligados (a novela usa créditos de quem não é da casa nem tem a própria chave). */
    boolean enabled();

    /** Créditos disponíveis (sem as reservas em andamento). */
    long balance(UUID userId);

    /**
     * Créditos que o vídeo usa: segundos × créditos por segundo na resolução (o ajuste de um vídeo pronto conta em
     * dobro).
     *
     * @param resolution {@code 480p} = rascunho; null = a resolução normal
     */
    long videoCredits(String resolution, int seconds, boolean edit);

    /** Créditos por segundo de vídeo na resolução (0 = não vende por créditos). */
    long videoCreditsPerSecond(String resolution);

    /**
     * Reserva os créditos (saem na hora).
     *
     * @return o id da reserva
     * @throws com.booksmith.common.error.ApiException 402 {@code wallet_insufficient} sem créditos
     */
    UUID reserve(UUID userId, long credits, String reason, UUID refId);

    /** O uso deu certo: a reserva é usada. Reserva já resolvida não muda. */
    void capture(UUID holdId);

    /** O uso falhou: os créditos voltam. Reserva já resolvida não muda. */
    void release(UUID holdId);
}
