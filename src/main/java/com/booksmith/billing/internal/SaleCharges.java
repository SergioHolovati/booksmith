package com.booksmith.billing.internal;

import com.booksmith.billing.api.SalePayments;
import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A cobrança da venda de livros ({@link SalePayments}). No Asaas: uma fatura {@code UNDEFINED} (o comprador escolhe
 * Pix ou cartão na página do Asaas), com {@code externalReference} = {@code sale:<id>} e split de valor fixo para a
 * carteira do autor. No local ({@code fake}): nada é cobrado; o webhook de teste confirma.
 */
@Slf4j
@Component
public class SaleCharges implements SalePayments {

    static final String REFERENCE_PREFIX = "sale:";
    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");

    private final SaleProperties properties;
    private final UserDirectory users;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final AsaasApi asaas;

    SaleCharges(SaleProperties properties, WalletProperties wallet, UserDirectory users, JdbcClient jdbc,
                ApplicationEventPublisher events, Clock clock) {
        this.properties = properties;
        this.users = users;
        this.events = events;
        this.clock = clock;
        boolean useAsaas = "asaas".equals(properties.provider()) && wallet.asaas().apiKey() != null
                && !wallet.asaas().apiKey().isBlank();
        this.asaas = useAsaas ? new AsaasApi(wallet.asaas(), jdbc) : null;
        if (properties.enabled() && "asaas".equals(properties.provider()) && !useAsaas) {
            throw new IllegalStateException("Venda de livros com Asaas exige ASAAS_API_KEY, ASAAS_BASE_URL e ASAAS_WEBHOOK_TOKEN");
        }
        if (!properties.onlyUsers().isEmpty() && "asaas".equals(properties.provider()) && !useAsaas) {
            log.warn("Venda de livros liberada para {} contas de teste, mas sem ASAAS_API_KEY: a compra vai falhar",
                    properties.onlyUsers().size());
        }
    }

    @Override
    public boolean enabledFor(UUID userId) {
        if ("off".equals(properties.provider())) {
            return false;
        }
        return properties.enabled() || (userId != null && properties.onlyUsers().contains(userId));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(String id, String invoiceUrl) {
    }

    @Override
    public Settings settings() {
        boolean on = properties.enabled() && !"off".equals(properties.provider());
        return new Settings(on, properties.feeCents(), properties.minAge(), properties.refundDays(),
                properties.refundReadPercent());
    }

    @Override
    public Checkout create(Charge charge) {
        if (asaas == null) {
            if ("fake".equals(properties.provider())) {
                return new Checkout("fake_sale_" + charge.saleId(), null);
            }
            throw unavailable(null);
        }
        UserDirectory.Payer payer = users.payer(charge.buyerId()).orElseThrow(() -> ApiException.unprocessable(
                "shelf_buyer_cpf_required", "Para comprar, complete o seu cadastro com o CPF (Perfil)."));
        try {
            String customer = asaas.customer(charge.buyerId(), payer);
            if (customer == null) {
                throw unavailable(null);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("customer", customer);
            body.put("billingType", "UNDEFINED");
            body.put("value", charge.totalCents() / 100.0);
            body.put("dueDate", LocalDate.now(clock.withZone(BRASILIA)).plusDays(1).toString());
            body.put("description", charge.description());
            body.put("externalReference", REFERENCE_PREFIX + charge.saleId());
            body.put("split", List.of(Map.of("walletId", charge.walletId(), "fixedValue", charge.authorCents() / 100.0)));
            RestClient http = asaas.http();
            Payment payment = http.post().uri("/payments").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(Payment.class);
            if (payment == null || payment.id() == null) {
                throw unavailable(null);
            }
            return new Checkout(payment.id(), payment.invoiceUrl());
        } catch (RestClientException e) {
            log.warn("Asaas recusou a cobrança da venda {}: {}", charge.saleId(), e.getMessage());
            throw unavailable(e);
        }
    }

    @Override
    public boolean refund(String paymentId) {
        if (asaas == null) {
            return paymentId != null && paymentId.startsWith("fake_");
        }
        try {
            asaas.http().post().uri("/payments/{id}/refund", paymentId).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of()).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientException e) {
            log.warn("Asaas recusou o estorno da venda {}: {}", paymentId, e.getMessage());
            return false;
        }
    }

    /**
     * Um aviso do webhook sobre uma cobrança de venda ({@code externalReference} começando com {@code sale:}).
     *
     * @return false se a referência não é de venda
     */
    public boolean webhook(String externalReference, String paymentId, SalePaymentUpdate.Status status,
                           Long paidCents) {
        if (externalReference == null || !externalReference.startsWith(REFERENCE_PREFIX)) {
            return false;
        }
        try {
            UUID saleId = UUID.fromString(externalReference.substring(REFERENCE_PREFIX.length()));
            events.publishEvent(new SalePaymentUpdate(saleId, paymentId, status, paidCents));
        } catch (IllegalArgumentException e) {
            log.warn("Webhook do Asaas com referência de venda inválida: {}", paymentId);
        }
        return true;
    }

    private static ApiException unavailable(Throwable cause) {
        ApiException e = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "shelf_payment_unavailable",
                "Não deu para gerar a cobrança agora. Tente de novo em alguns minutos.");
        return cause == null ? e : e.causedBy(cause);
    }
}
