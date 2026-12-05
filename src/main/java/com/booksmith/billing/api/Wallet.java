package com.booksmith.billing.api;

import java.util.UUID;

/**
 * O saldo pré-pago da conta, em centavos de real (05/12/2026). Nunca fica negativo: quem usa algo pago reserva o valor
 * antes ({@link #reserve}), cobra quando o uso deu certo ({@link #capture}) e devolve quando falhou ou foi recusado
 * ({@link #release}).
 */
public interface Wallet {

    /** O saldo está ligado (a novela cobra do saldo de quem não é da casa nem tem a própria chave). */
    boolean enabled();

    /** Saldo disponível (sem as reservas em andamento). */
    long balance(UUID userId);

    /**
     * Preço do vídeo, em centavos: segundos × preço do gerador na resolução (o ajuste de um vídeo pronto conta em
     * dobro).
     *
     * @param resolution {@code 480p} = rascunho (preço {@code <gerador>-draft}); null = a resolução normal
     */
    long videoCents(String provider, String resolution, int seconds, boolean edit);

    default long videoCents(String provider, int seconds, boolean edit) {
        return videoCents(provider, null, seconds, edit);
    }

    /** Preço por segundo do gerador na resolução, em centavos (0 = sem preço, não vende pelo saldo). */
    long videoCentsPerSecond(String provider, String resolution);

    default long videoCentsPerSecond(String provider) {
        return videoCentsPerSecond(provider, null);
    }

    /**
     * Reserva o valor (sai do saldo na hora).
     *
     * @return o id da reserva
     * @throws com.booksmith.common.error.ApiException 402 {@code wallet_insufficient} sem saldo
     */
    UUID reserve(UUID userId, long cents, String reason, UUID refId);

    /** O uso deu certo: a reserva vira cobrança. Reserva já resolvida não muda. */
    void capture(UUID holdId);

    /** O uso falhou: o valor volta para o saldo. Reserva já resolvida não muda. */
    void release(UUID holdId);
}
