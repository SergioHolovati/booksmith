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

    /** Preço do vídeo, em centavos: segundos × preço do gerador (o ajuste de um vídeo pronto conta em dobro). */
    long videoCents(String provider, int seconds, boolean edit);

    /** Preço por segundo do gerador, em centavos (0 = sem preço, o gerador não aceita saldo). */
    long videoCentsPerSecond(String provider);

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
