package com.booksmith.billing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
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

    private final RestClient http;
    private final JdbcClient jdbc;
    private final Clock clock;

    AsaasPix(WalletProperties.Asaas asaas, JdbcClient jdbc, Clock clock) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(factory).baseUrl(asaas.baseUrl())
                .defaultHeader("access_token", asaas.apiKey())
                .defaultHeader("User-Agent", "Booksmith")
                .build();
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Created(String id) {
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
            String customer = customer(userId, payer);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("customer", customer);
            body.put("billingType", "PIX");
            body.put("value", cents / 100.0);
            body.put("dueDate", LocalDate.now(clock.withZone(BRASILIA)).plusDays(1).toString());
            body.put("description", "Recarga de saldo Booksmith");
            body.put("externalReference", topupId.toString());
            Created payment = http.post().uri("/payments").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(Created.class);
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

    private String customer(UUID userId, UserDirectory.Payer payer) {
        String saved = jdbc.sql("select customer_id from billing.payment_customers where user_id = :user and provider = 'asaas'")
                .param("user", userId).query(String.class).optional().orElse(null);
        if (saved != null) {
            return saved;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", payer.name());
        body.put("cpfCnpj", payer.cpf());
        body.put("email", payer.email());
        body.put("externalReference", userId.toString());
        // Os avisos de cobrança saem pelo app; o Asaas não manda e-mail nem SMS por conta própria
        body.put("notificationDisabled", true);
        Created created = http.post().uri("/customers").contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(Created.class);
        if (created == null || created.id() == null) {
            throw unavailable(null);
        }
        jdbc.sql("""
                        insert into billing.payment_customers (user_id, provider, customer_id) values (:user, 'asaas', :id)
                        on conflict (user_id) do update set customer_id = excluded.customer_id, provider = 'asaas'
                        """)
                .param("user", userId).param("id", created.id()).update();
        return created.id();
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
