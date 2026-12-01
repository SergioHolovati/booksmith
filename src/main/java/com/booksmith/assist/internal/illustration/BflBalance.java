package com.booksmith.assist.internal.illustration;

import com.booksmith.common.costs.BalanceSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Os créditos que sobram na BFL (FLUX), pela chave do servidor ({@code GET /v1/credits}). Guarda a resposta por dois
 * minutos: a aba Custos pode ser recarregada à vontade sem martelar o fornecedor.
 */
@Slf4j
@Component
class BflBalance implements BalanceSource {

    static final String CONSOLE = "https://dashboard.bfl.ai";
    private static final Duration TTL = Duration.ofMinutes(2);

    private final IllustrationProperties properties;
    private final RestClient http;
    private final Clock clock;
    private Balance cached;
    private Instant cachedAt = Instant.EPOCH;

    @org.springframework.beans.factory.annotation.Autowired
    BflBalance(IllustrationProperties properties, Clock clock) {
        this(RestClient.builder().requestFactory(timeouts()), properties, clock);
    }

    BflBalance(RestClient.Builder builder, IllustrationProperties properties, Clock clock) {
        this.properties = properties;
        this.http = builder.build();
        this.clock = clock;
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(8));
        return factory;
    }

    @Override
    public synchronized Balance balance() {
        Instant now = Instant.now(clock);
        if (cached != null && cachedAt.plus(TTL).isAfter(now)) {
            return cached;
        }
        cached = read();
        cachedAt = now;
        return cached;
    }

    private Balance read() {
        String key = properties.flux().apiKey();
        if (!"flux".equals(properties.effectiveProvider()) || key == null || key.isBlank()) {
            return new Balance("FLUX (BFL)", null, "credits", "Ilustrações com IA desligadas neste servidor.", CONSOLE);
        }
        try {
            JsonNode body = http.get().uri(properties.flux().baseUrl() + "/v1/credits").header("x-key", key)
                    .retrieve().body(JsonNode.class);
            JsonNode credits = body == null ? null : body.get("credits");
            if (credits == null || !credits.isNumber()) {
                return new Balance("FLUX (BFL)", null, "credits", "A BFL não informou o saldo.", CONSOLE);
            }
            return new Balance("FLUX (BFL)", credits.asDouble(), "credits", null, CONSOLE);
        } catch (RuntimeException e) {
            log.warn("Saldo da BFL indisponível: {}", e.getMessage());
            return new Balance("FLUX (BFL)", null, "credits", "Não deu para consultar a BFL agora.", CONSOLE);
        }
    }
}
