package com.booksmith.billing.internal;

import com.booksmith.identity.api.UserDirectory;

import java.time.LocalDate;
import java.util.UUID;

/** Quem cria e cancela a assinatura: o Asaas ou o de teste (local). */
interface RecurringGateway {

    /**
     * @param providerId o id da assinatura no fornecedor (os pagamentos do webhook voltam com ele)
     * @param url        a fatura do primeiro pagamento, onde a pessoa escolhe Pix, cartão ou boleto
     */
    record Checkout(String providerId, String url) {
    }

    String name();

    Checkout create(UUID userId, UserDirectory.Payer payer, Offer offer, UUID recurringId, LocalDate firstDue);

    /** Encerra a assinatura no fornecedor (as cobranças ainda não pagas somem; as pagas ficam). */
    void cancel(String providerId);

    /**
     * Devolve um pagamento já feito (arrependimento): Pix volta para a conta, cartão é estornado.
     *
     * @return false se o fornecedor recusou
     */
    boolean refund(String paymentId);
}
