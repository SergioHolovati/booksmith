package com.booksmith.billing.internal;

import com.booksmith.identity.api.UserDirectory;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Assinatura de teste (ambiente local): nada é cobrado. A "fatura" volta para Meu plano; o webhook de teste, com o
 * token local e o id {@code fake_sub_<assinatura>}, confirma o pagamento.
 */
class FakeRecurring implements RecurringGateway {

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public Checkout create(UUID userId, UserDirectory.Payer payer, Offer offer, UUID recurringId, LocalDate firstDue) {
        String id = "fake_sub_" + recurringId;
        return new Checkout(id, "/plano?pagamento=teste&assinatura=" + id);
    }

    @Override
    public void cancel(String providerId) {
        // nada a cancelar fora daqui
    }

    @Override
    public boolean refund(String paymentId) {
        return paymentId != null;
    }
}
