package com.booksmith.billing.internal;

import com.booksmith.billing.api.Plan;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class RecurringBillingTest {

    @Test
    void aMonthlyPaymentCoversOneMonthFromItsDueDateInBrasilia() {
        Instant until = RecurringBilling.paidUntil(LocalDate.of(2026, 12, 11), Offer.MONTHLY, null);
        // 11/01/2027 00:00 em Brasília = 03:00 UTC
        assertThat(until).isEqualTo(Instant.parse("2027-01-11T03:00:00Z"));
    }

    @Test
    void aYearlyPaymentCoversOneYear() {
        Instant until = RecurringBilling.paidUntil(LocalDate.of(2026, 12, 11), Offer.YEARLY, null);
        assertThat(until).isEqualTo(Instant.parse("2027-12-11T03:00:00Z"));
    }

    @Test
    void aRepeatedOrLateNoticeNeverShortensWhatWasAlreadyPaid() {
        Instant alreadyPaid = Instant.parse("2027-02-11T03:00:00Z");
        // O aviso da cobrança de dezembro chega depois do de janeiro (ou repetido)
        assertThat(RecurringBilling.paidUntil(LocalDate.of(2026, 12, 11), Offer.MONTHLY, alreadyPaid))
                .isEqualTo(alreadyPaid);
        // O de fevereiro estende
        assertThat(RecurringBilling.paidUntil(LocalDate.of(2027, 2, 11), Offer.MONTHLY, alreadyPaid))
                .isEqualTo(Instant.parse("2027-03-11T03:00:00Z"));
    }

    @Test
    void theEndOfTheMonthRollsToTheLastDayOfTheNextOne() {
        // 31/01 + 1 mês = 28/02 (nunca pula para março)
        Instant until = RecurringBilling.paidUntil(LocalDate.of(2027, 1, 31), Offer.MONTHLY, null);
        assertThat(until).isEqualTo(Instant.parse("2027-02-28T03:00:00Z"));
    }

    @Test
    void everyOfferHasThePriceItShowsAndACycleTheProviderKnows() {
        for (Offer offer : Offer.all(new BillingProperties.Offers(null, null, null, null))) {
            String shown = "R$ " + (offer.cents() % 100 == 0 ? String.valueOf(offer.cents() / 100)
                    : "%d,%02d".formatted(offer.cents() / 100, offer.cents() % 100));
            assertThat(offer.price()).as(offer.key()).isEqualTo(shown);
            assertThat(offer.cycle()).isIn(Offer.MONTHLY, Offer.YEARLY);
            assertThat(offer.period()).isEqualTo(Offer.YEARLY.equals(offer.cycle()) ? "por ano" : "por mês");
            assertThat(offer.plan()).isIn(Plan.ESCRITOR, Plan.AUTOR);
        }
    }

    @Test
    void theCheckoutIsOffUnlessAProviderIsSet() {
        assertThat(new BillingProperties.Checkout(null, 0, 0).on()).isFalse();
        assertThat(new BillingProperties.Checkout("off", 0, 0).on()).isFalse();
        BillingProperties.Checkout asaas = new BillingProperties.Checkout("asaas", 0, 0);
        assertThat(asaas.on()).isTrue();
        assertThat(asaas.graceDays()).isEqualTo(5);
        assertThat(asaas.minAge()).isEqualTo(18);
    }
}
