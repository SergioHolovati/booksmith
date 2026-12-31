package com.booksmith.billing.web;

import com.booksmith.billing.api.SalePayments;
import com.booksmith.billing.internal.RecurringBilling;
import com.booksmith.billing.internal.SaleCharges;
import com.booksmith.billing.internal.WalletTopups;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;

/**
 * Webhook do Asaas (sem login; vale o token do cabeçalho {@code asaas-access-token}, configurado no painel do Asaas).
 * Pago ({@code PAYMENT_RECEIVED} ou {@code PAYMENT_CONFIRMED}) credita a recarga; vencido ou apagado marca como
 * vencida. Responde 200 a todo evento com token certo, senão o Asaas para a fila de avisos.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class WalletWebhookController {

    private static final Set<String> PAID = Set.of("PAYMENT_RECEIVED", "PAYMENT_CONFIRMED");
    private static final Set<String> GONE = Set.of("PAYMENT_OVERDUE", "PAYMENT_DELETED");

    private static final Set<String> TAKEN_BACK = Set.of("PAYMENT_REFUNDED", "PAYMENT_CHARGEBACK_REQUESTED");

    private final WalletTopups topups;
    private final RecurringBilling recurring;
    private final SaleCharges sales;

    /** {@code subscription}: o id da assinatura, quando a cobrança é de uma (senão é recarga Pix). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(String id, Double value, String billingType, String subscription, String dueDate, String invoiceUrl,
                   String externalReference) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Subscription(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Event(String event, Payment payment, Subscription subscription) {
    }

    @PostMapping("/api/v1/webhooks/asaas")
    ResponseEntity<Void> receive(@RequestHeader(name = "asaas-access-token", required = false) String token,
                                 @RequestBody(required = false) Event event) {
        if (!topups.webhookTokenOk(token)) {
            log.warn("Webhook do Asaas com token errado: recusado");
            return ResponseEntity.status(401).build();
        }
        if (event != null && "SUBSCRIPTION_DELETED".equals(event.event()) && event.subscription() != null) {
            recurring.deletedAtProvider(event.subscription().id());
            return ResponseEntity.ok().build();
        }
        if (event == null || event.payment() == null || event.payment().id() == null) {
            return ResponseEntity.ok().build();
        }
        if (sale(event.event(), event.payment())) {
            return ResponseEntity.ok().build();
        }
        if (event.payment().subscription() != null && !event.payment().subscription().isBlank()) {
            subscription(event.event(), event.payment());
            return ResponseEntity.ok().build();
        }
        if (PAID.contains(event.event())) {
            var credited = topups.paid(event.payment().id(), event.payment().value() == null ? 0 : event.payment().value());
            credited.ifPresent(topups::notifyPaid);
            log.info("Webhook do Asaas: {} {} ({})", event.event(), event.payment().id(),
                    credited.isPresent() ? "creditado" : "já estava");
        } else if (TAKEN_BACK.contains(event.event())) {
            topups.refunded(event.payment().id());
        } else if (GONE.contains(event.event())) {
            topups.expired(event.payment().id());
        }
        return ResponseEntity.ok().build();
    }

    /** Cobrança de venda de livro na Estante ({@code externalReference} = {@code sale:<id>}): avisa a Estante. */
    private boolean sale(String type, Payment payment) {
        SalePayments.SalePaymentUpdate.Status status = PAID.contains(type) ? SalePayments.SalePaymentUpdate.Status.PAID
                : TAKEN_BACK.contains(type) ? SalePayments.SalePaymentUpdate.Status.REFUNDED
                : GONE.contains(type) ? SalePayments.SalePaymentUpdate.Status.EXPIRED : null;
        if (payment.externalReference() == null || !payment.externalReference().startsWith("sale:")) {
            return false;
        }
        if (status != null) {
            sales.webhook(payment.externalReference(), payment.id(), status,
                    payment.value() == null ? null : Math.round(payment.value() * 100));
            log.info("Webhook do Asaas: {} {} (venda)", type, payment.id());
        }
        return true;
    }

    /** Cobrança de assinatura: pago concede o plano; nova avisa a fatura; vencida avisa (ou encerra a 1ª); estorno tira. */
    private void subscription(String type, Payment payment) {
        String sub = payment.subscription();
        LocalDate due = date(payment.dueDate());
        if (PAID.contains(type)) {
            recurring.paid(sub, payment.id(), due);
        } else if ("PAYMENT_CREATED".equals(type)) {
            recurring.invoiced(sub, due, payment.invoiceUrl());
        } else if ("PAYMENT_OVERDUE".equals(type)) {
            recurring.overdue(sub);
        } else if (TAKEN_BACK.contains(type)) {
            recurring.refunded(sub);
        }
        log.info("Webhook do Asaas: {} {} (assinatura {})", type, payment.id(), sub);
    }

    private static LocalDate date(String text) {
        try {
            return text == null || text.isBlank() ? null : LocalDate.parse(text.strip().substring(0, 10));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
