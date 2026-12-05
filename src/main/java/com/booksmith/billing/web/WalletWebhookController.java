package com.booksmith.billing.web;

import com.booksmith.billing.internal.WalletTopups;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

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
    private static final Set<String> GONE = Set.of("PAYMENT_OVERDUE", "PAYMENT_DELETED", "PAYMENT_REFUNDED");

    private final WalletTopups topups;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(String id, Double value, String billingType) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Event(String event, Payment payment) {
    }

    @PostMapping("/api/v1/webhooks/asaas")
    ResponseEntity<Void> receive(@RequestHeader(name = "asaas-access-token", required = false) String token,
                                 @RequestBody(required = false) Event event) {
        if (!topups.webhookTokenOk(token)) {
            log.warn("Webhook do Asaas com token errado: recusado");
            return ResponseEntity.status(401).build();
        }
        if (event == null || event.payment() == null || event.payment().id() == null) {
            return ResponseEntity.ok().build();
        }
        if (PAID.contains(event.event())) {
            var credited = topups.paid(event.payment().id(), event.payment().value() == null ? 0 : event.payment().value());
            credited.ifPresent(topups::notifyPaid);
            log.info("Webhook do Asaas: {} {} ({})", event.event(), event.payment().id(),
                    credited.isPresent() ? "creditado" : "já estava");
        } else if (GONE.contains(event.event())) {
            topups.expired(event.payment().id());
        }
        return ResponseEntity.ok().build();
    }
}
