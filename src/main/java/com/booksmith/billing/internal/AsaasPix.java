package com.booksmith.billing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Pix pelo Asaas (API v3): o cliente (nome e CPF, exigidos no Pix) é criado na primeira recarga e guardado; cada
 * recarga é uma cobrança {@code PIX} com vencimento no dia seguinte e {@code externalReference} = a recarga. A
 * confirmação chega pelo webhook ({@link WalletWebhookController}).
 */
@Slf4j
class AsaasPix implements PixGateway {

    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter EXPIRES = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AsaasApi asaas;
    private final RestClient http;
    private final Clock clock;

    AsaasPix(AsaasApi asaas, Clock clock) {
        this.asaas = asaas;
        this.http = asaas.http();
        this.clock = clock;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record QrCode(String encodedImage, String payload, String expirationDate) {
    }

    @Override
    public String name() {
        return "asaas";
    }

    @Override
    public Charge create(UUID userId, UserDirectory.Payer payer, long cents, UUID topupId) {
        try {
            String customer = asaas.customer(userId, payer);
            if (customer == null) {
                throw unavailable(null);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("customer", customer);
            body.put("billingType", "PIX");
            body.put("value", cents / 100.0);
            body.put("dueDate", LocalDate.now(clock.withZone(BRASILIA)).plusDays(1).toString());
            body.put("description", "Recarga de saldo Booksmith");
            body.put("externalReference", topupId.toString());
            AsaasApi.Created payment = http.post().uri("/payments").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(AsaasApi.Created.class);
            if (payment == null || payment.id() == null) {
                throw unavailable(null);
            }
            QrCode qr = http.get().uri("/payments/{id}/pixQrCode", payment.id()).retrieve().body(QrCode.class);
            if (qr == null || qr.payload() == null) {
                throw unavailable(null);
            }
            return new Charge(payment.id(), qr.payload(), qr.encodedImage(), expires(qr.expirationDate()));
        } catch (RestClientException e) {
            log.warn("Asaas recusou a recarga {}: {}", topupId, e.getMessage());
            throw unavailable(e);
        }
    }


    private static Instant expires(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.strip(), EXPIRES).atZone(BRASILIA).toInstant();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ApiException unavailable(Throwable cause) {
        ApiException e = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "wallet_pix_unavailable",
                "Não deu para gerar o Pix agora. Tente de novo em alguns minutos.");
        return cause == null ? e : e.causedBy(cause);
    }
}
