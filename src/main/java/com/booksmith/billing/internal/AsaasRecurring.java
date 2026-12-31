package com.booksmith.billing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Assinatura pelo Asaas (API v3, {@code /subscriptions}): {@code billingType UNDEFINED} deixa a pessoa escolher Pix,
 * cartão ou boleto na fatura do Asaas (os dados do cartão nunca passam por aqui). A primeira cobrança vence hoje; a
 * fatura dela é para onde o app manda a pessoa. Cada pagamento volta pelo webhook com o id da assinatura.
 */
@Slf4j
class AsaasRecurring implements RecurringGateway {

    private final AsaasApi asaas;

    AsaasRecurring(AsaasApi asaas) {
        this.asaas = asaas;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Subscription(String id, String paymentLink) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(String id, String invoiceUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payments(List<Payment> data) {
    }

    @Override
    public String name() {
        return "asaas";
    }

    @Override
    public Checkout create(UUID userId, UserDirectory.Payer payer, Offer offer, UUID recurringId, LocalDate firstDue) {
        try {
            String customer = asaas.customer(userId, payer);
            if (customer == null) {
                throw unavailable(null);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("customer", customer);
            body.put("billingType", "UNDEFINED");
            body.put("value", offer.cents() / 100.0);
            body.put("nextDueDate", firstDue.toString());
            body.put("cycle", offer.cycle());
            body.put("description", "Booksmith, plano " + offer.plan().label()
                    + (Offer.YEARLY.equals(offer.cycle()) ? " (anual)" : " (mensal)"));
            body.put("externalReference", recurringId.toString());
            Subscription created = asaas.http().post().uri("/subscriptions").contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(Subscription.class);
            if (created == null || created.id() == null) {
                throw unavailable(null);
            }
            Payments payments = asaas.http().get().uri("/subscriptions/{id}/payments", created.id()).retrieve()
                    .body(Payments.class);
            String url = payments == null || payments.data() == null ? null : payments.data().stream()
                    .map(Payment::invoiceUrl).filter(u -> u != null && !u.isBlank()).findFirst().orElse(null);
            if (url == null) {
                url = created.paymentLink();
            }
            if (url == null) {
                // Sem fatura para mostrar, a assinatura não serve: desfaz para não cobrar no escuro
                cancel(created.id());
                throw unavailable(null);
            }
            return new Checkout(created.id(), url);
        } catch (RestClientException e) {
            log.warn("Asaas recusou a assinatura {}: {}", recurringId, e.getMessage());
            throw unavailable(e);
        }
    }

    @Override
    public void cancel(String providerId) {
        try {
            asaas.http().delete().uri("/subscriptions/{id}", providerId).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            log.info("Assinatura {} já não existia no Asaas", providerId);
        }
    }

    @Override
    public boolean refund(String paymentId) {
        try {
            asaas.http().post().uri("/payments/{id}/refund", paymentId).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of()).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientException e) {
            log.warn("Asaas recusou o estorno do pagamento {}: {}", paymentId, e.getMessage());
            return false;
        }
    }

    private static ApiException unavailable(Throwable cause) {
        ApiException e = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "plan_checkout_unavailable",
                "Não deu para abrir o pagamento agora. Tente de novo em alguns minutos.");
        return cause == null ? e : e.causedBy(cause);
    }
}
