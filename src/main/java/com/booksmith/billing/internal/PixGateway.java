package com.booksmith.billing.internal;

import com.booksmith.identity.api.UserDirectory;

import java.time.Instant;
import java.util.UUID;

/** Quem gera a cobrança Pix da recarga: o Asaas ou o de teste (local). */
interface PixGateway {

    /**
     * @param paymentId o id da cobrança no fornecedor (o webhook volta com ele)
     * @param payload   o Pix copia e cola
     * @param image     o QR code em PNG, base64 (sem o prefixo data:)
     */
    record Charge(String paymentId, String payload, String image, Instant expiresAt) {
    }

    String name();

    Charge create(UUID userId, UserDirectory.Payer payer, long cents, UUID topupId);
}
