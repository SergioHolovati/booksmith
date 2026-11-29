package com.booksmith.identity.internal.document;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Set;

/**
 * Consulta CPF v3 do Serpro (Receita Federal): {@code GET {base}/cpf/{cpf}/{DDMMAAAA}} com um token OAuth2
 * (client_credentials, ~1 hora, renovado antes de vencer ou num 401). Cobra 200, 206 e 404; não cobra 400, 401, 403
 * e 5xx. Situações: 0 Regular, 2 Suspensa, 3 Titular falecido, 4 Pendente de regularização, 5 Cancelada por
 * multiplicidade, 8 Nula, 9 Cancelada de ofício. Suspensa e pendente valem (são comuns e não dizem nada da idade);
 * falecido, nula e cancelada, não.
 */
@Slf4j
class SerproCpfVerifier implements CpfVerifier {

    static final Set<String> BLOCKED_STATUS = Set.of("3", "5", "8", "9");
    private static final DateTimeFormatter BIRTH = DateTimeFormatter.ofPattern("ddMMyyyy");

    private final RestClient http;
    private final JsonMapper jsonMapper;
    private final CpfProperties.Serpro config;
    private final Clock clock;
    private String token;
    private Instant tokenExpiresAt = Instant.EPOCH;

    SerproCpfVerifier(CpfProperties.Serpro config, JsonMapper jsonMapper, Clock clock) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
        this.jsonMapper = jsonMapper;
        this.config = config;
        this.clock = clock;
    }

    @Override
    public String provider() {
        return "serpro";
    }

    @Override
    public Result verify(String cpf, LocalDate birthDate) {
        try {
            return query(cpf, birthDate, true);
        } catch (RestClientException | IllegalStateException e) {
            log.warn("Consulta CPF do Serpro indisponível ({}): {}", Cpf.masked(cpf), e.getMessage());
            return Result.of(Outcome.UNAVAILABLE);
        }
    }

    private Result query(String cpf, LocalDate birthDate, boolean retryOnUnauthorized) {
        String url = config.baseUrl().replaceAll("/+$", "") + "/cpf/" + cpf + "/" + BIRTH.format(birthDate);
        try {
            String body = http.get().uri(url).accept(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + token())
                    .retrieve().body(String.class);
            return found(body == null ? null : jsonMapper.readTree(body));
        } catch (RestClientResponseException e) {
            HttpStatusCode status = e.getStatusCode();
            if (status.value() == 401 && retryOnUnauthorized) {
                discardToken();
                return query(cpf, birthDate, false);
            }
            if (status.value() == 404) {
                String code = errorCode(e.getResponseBodyAsString(StandardCharsets.UTF_8));
                return Result.of("DATA_NASCIMENTO_DIVERGENTE".equals(code) ? Outcome.BIRTH_MISMATCH : Outcome.NOT_FOUND);
            }
            if (status.value() == 400) {
                // CPF_INVALIDO ou DATA_NASCIMENTO_INVALIDA: os dígitos já foram conferidos aqui, então é a data
                return Result.of(Outcome.NOT_FOUND);
            }
            log.warn("Consulta CPF do Serpro respondeu {} ({})", status.value(), Cpf.masked(cpf));
            return Result.of(Outcome.UNAVAILABLE);
        }
    }

    private Result found(JsonNode json) {
        if (json == null) {
            return Result.of(Outcome.UNAVAILABLE);
        }
        String code = json.path("situacao").path("codigo").asString("");
        String status = json.path("situacao").path("descricao").asString(null);
        String name = json.path("nome").asString(null);
        return new Result(BLOCKED_STATUS.contains(code) ? Outcome.IRREGULAR : Outcome.VERIFIED, name, status);
    }

    private String errorCode(String body) {
        try {
            return body == null || body.isBlank() ? "" : jsonMapper.readTree(body).path("erro").asString("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** O Serpro recusou o token (401): o próximo pedido busca outro. */
    private synchronized void discardToken() {
        token = null;
        tokenExpiresAt = Instant.EPOCH;
    }

    /** O token OAuth2, renovado 5 minutos antes de vencer. */
    private synchronized String token() {
        Instant now = Instant.now(clock);
        if (token != null && now.isBefore(tokenExpiresAt)) {
            return token;
        }
        if (config.consumerKey() == null || config.consumerKey().isBlank()) {
            throw new IllegalStateException("Sem SERPRO_CONSUMER_KEY");
        }
        String basic = Base64.getEncoder().encodeToString(
                (config.consumerKey() + ":" + config.consumerSecret()).getBytes(StandardCharsets.UTF_8));
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        String body = http.post().uri(config.tokenUrl()).header("Authorization", "Basic " + basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class);
        JsonNode json = jsonMapper.readTree(body == null ? "{}" : body);
        String value = json.path("access_token").asString("");
        if (value.isEmpty()) {
            throw new IllegalStateException("O Serpro não devolveu o token");
        }
        long seconds = json.path("expires_in").asLong(3000);
        token = value;
        tokenExpiresAt = now.plusSeconds(Math.max(60, seconds - 300));
        return token;
    }
}
