package com.booksmith.billing.internal;

import com.booksmith.identity.api.UserDirectory;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A conta do Asaas (API v3), usada pela recarga Pix e pela assinatura: o cliente HTTP com a chave e o cliente do
 * Asaas de cada pessoa (nome, CPF e e-mail), criado no primeiro pagamento e guardado em
 * {@code billing.payment_customers}.
 */
class AsaasApi {

    private final RestClient http;
    private final JdbcClient jdbc;

    AsaasApi(WalletProperties.Asaas asaas, JdbcClient jdbc) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(factory).baseUrl(asaas.baseUrl())
                .defaultHeader("access_token", asaas.apiKey())
                .defaultHeader("User-Agent", "Booksmith")
                .build();
        this.jdbc = jdbc;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Created(String id) {
    }

    RestClient http() {
        return http;
    }

    /** O id do cliente no Asaas (cria na primeira vez); null se o Asaas não devolveu o cliente. */
    String customer(UUID userId, UserDirectory.Payer payer) {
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
            return null;
        }
        jdbc.sql("""
                        insert into billing.payment_customers (user_id, provider, customer_id) values (:user, 'asaas', :id)
                        on conflict (user_id) do update set customer_id = excluded.customer_id, provider = 'asaas'
                        """)
                .param("user", userId).param("id", created.id()).update();
        return created.id();
    }
}
