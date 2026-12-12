package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * fal.ai pela fila ({@code queue.fal.run}): o POST devolve {@code status_url} e {@code response_url}; o status vai de
 * IN_QUEUE a IN_PROGRESS e COMPLETED; o resultado traz {@code video.url} (no CDN do fal). Só consulta e baixa de
 * endereços do fal: as URLs vêm da resposta e o servidor nunca deve buscar um endereço qualquer.
 */
@Slf4j
class FalVideoClient implements VideoModel {

    /** O saldo consultado vale por este tempo (a tela do roteiro pergunta a cada 10 segundos). */
    static final Duration BALANCE_TTL = Duration.ofMinutes(2);
    /** Depois de o fal.ai recusar por falta de crédito, não tenta de novo por este tempo. */
    static final Duration REFUSED_PAUSE = Duration.ofMinutes(15);

    private final RestClient http;
    private final VideoProperties properties;
    private final java.time.Clock clock;
    /** Avisa a equipe (alerta e backoffice) quando a chave do Booksmith fica sem crédito. */
    private java.util.function.Consumer<Object> events = event -> { };
    /** O estado do crédito de cada chave (a nossa e a de cada autor), pela impressão digital da chave. */
    private final Map<String, Credit> credits = new java.util.concurrent.ConcurrentHashMap<>();

    /** O que se sabe do crédito de uma chave. */
    private static final class Credit {
        private java.time.Instant pausedUntil;
        private java.time.Instant checkedAt;
        private boolean low;
    }

    FalVideoClient(VideoProperties properties) {
        this(RestClient.builder().requestFactory(timeouts()), properties, java.time.Clock.systemUTC());
    }

    FalVideoClient(RestClient.Builder builder, VideoProperties properties, java.time.Clock clock) {
        this.http = builder.build();
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Sem crédito: o fal.ai recusou por saldo há pouco, ou o saldo (com a chave só de leitura) está abaixo do mínimo.
     * Recarregar libera sozinho: o saldo é consultado de novo a cada {@link #BALANCE_TTL}.
     */
    @Override
    public boolean outOfCredit(String apiKey) {
        Credit credit = credits.computeIfAbsent(fingerprint(apiKey), k -> new Credit());
        synchronized (credit) {
            java.time.Instant now = clock.instant();
            if (credit.pausedUntil != null && now.isBefore(credit.pausedUntil)) {
                return true;
            }
            // A nossa conta: só com a chave de leitura do saldo; a do autor: a própria chave (se o preset deixar)
            String reader = apiKey == null ? properties.billingKey() : apiKey;
            if (reader == null || reader.isBlank()) {
                return false;
            }
            if (credit.checkedAt != null && now.isBefore(credit.checkedAt.plus(BALANCE_TTL))) {
                return credit.low;
            }
            Double balance = balance(reader);
            credit.checkedAt = now;
            boolean low = balance != null && balance < (apiKey == null ? properties.minCredit() : OWN_MIN_CREDIT);
            if (low && !credit.low) {
                log.warn("fal.ai ({}): saldo de US$ {} abaixo do mínimo; geração de vídeo pausada",
                        apiKey == null ? "Booksmith" : "chave do autor", balance);
            }
            credit.low = low;
            return low;
        }
    }

    /** Com a chave do autor, pausa só quando o saldo dele não paga mais nada. */
    static final double OWN_MIN_CREDIT = 0.5;

    @Override
    public Double balance(String apiKey) {
        String reader = apiKey == null ? properties.billingKey() : apiKey;
        return reader == null || reader.isBlank() ? null : balanceWith(reader);
    }

    /** O saldo da conta no fal.ai (US$); null se não deu para consultar (aí não bloqueia por isso). */
    private Double balanceWith(String key) {
        try {
            JsonNode billing = http.get().uri("https://api.fal.ai/v1/account/billing?expand=credits")
                    .header("Authorization", "Key " + key).accept(MediaType.APPLICATION_JSON)
                    .retrieve().body(JsonNode.class);
            JsonNode value = billing == null ? null : billing.path("credits").path("current_balance");
            return value == null || !value.isNumber() ? null : value.doubleValue();
        } catch (RestClientException e) {
            log.info("fal.ai: o saldo não está disponível para esta chave: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Consulta que não gasta nada: o status de um pedido que não existe. Chave aceita = 404; recusada = 401/403 (403
     * por saldo esgotado ainda é uma chave válida).
     */
    @Override
    public KeyCheck verifyKey(String apiKey) {
        try {
            http.get().uri("https://queue.fal.run/fal-ai/fast-sdxl/requests/00000000-0000-0000-0000-000000000000/status")
                    .header("Authorization", "Key " + apiKey).accept(MediaType.APPLICATION_JSON).retrieve().toBodilessEntity();
            return KeyCheck.VALID;
        } catch (HttpClientErrorException e) {
            int code = e.getStatusCode().value();
            if (code == 404) {
                return KeyCheck.VALID;
            }
            if (code == 401 || (code == 403 && !creditRefusal(e))) {
                return KeyCheck.INVALID;
            }
            return code == 403 ? KeyCheck.VALID : KeyCheck.UNKNOWN;
        } catch (RestClientException e) {
            return KeyCheck.UNKNOWN;
        }
    }

    private String keyOf(String apiKey) {
        return apiKey == null ? properties.apiKey() : apiKey;
    }

    /** Para guardar o estado de cada chave sem guardar a chave. */
    private static String fingerprint(String apiKey) {
        if (apiKey == null) {
            return "booksmith";
        }
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(apiKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Liga o aviso de "sem crédito" aos eventos do Spring (o {@code VideoConfig} chama). */
    FalVideoClient publishingTo(java.util.function.Consumer<Object> events) {
        this.events = events;
        return this;
    }

    /** O fal.ai recusa com 402, ou 403 "User is locked. Reason: Exhausted balance". */
    static boolean creditRefusal(HttpClientErrorException e) {
        if (e.getStatusCode().value() == 402) {
            return true;
        }
        String body = e.getResponseBodyAsString().toLowerCase(Locale.ROOT);
        return e.getStatusCode().value() == 403
                && (body.contains("balance") || body.contains("locked") || body.contains("credit"));
    }

    static SimpleClientHttpRequestFactory timeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(90));
        return factory;
    }

    @Override
    public String provider() {
        return "fal";
    }

    @Override
    public String model() {
        return properties.model();
    }

    @Override
    public int seconds() {
        return properties.seconds();
    }

    /** O Seedance faz 5, 10 e 15 segundos; o Kling só 5 e 10. */
    @Override
    public int lengthOf(int wanted) {
        if (wanted <= 0) {
            return seconds();
        }
        return properties.seedance() ? wanted : wanted >= 10 ? 10 : 5;
    }

    @Override
    public boolean usesReferences() {
        return properties.seedance();
    }

    @Override
    public Job submit(Shot shot) {
        Map<String, Object> body = body(shot);
        JsonNode started;
        try {
            started = http.post().uri("https://queue.fal.run/" + endpoint(shot))
                    .header("Authorization", "Key " + keyOf(shot.apiKey()))
                    .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException e) {
            log.warn("fal.ai recusou o pedido de vídeo: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
            if (creditRefusal(e)) {
                if (shot.apiKey() == null) {
                    events.accept(new com.booksmith.common.alerts.SecurityIncident(
                            com.booksmith.common.alerts.SecurityIncident.Kind.PROVIDER_NO_CREDIT, "fal"));
                }
                Credit credit = credits.computeIfAbsent(fingerprint(shot.apiKey()), k -> new Credit());
                synchronized (credit) {
                    credit.pausedUntil = clock.instant().plus(REFUSED_PAUSE);
                }
                throw (shot.apiKey() == null ? VideoModel.noCredit() : VideoModel.noOwnCredit()).causedBy(e);
            }
            if (shot.apiKey() != null && e.getStatusCode().value() == 401) {
                throw ApiException.unprocessable("video_own_key_invalid",
                        "A fal.ai não aceitou a sua chave. Confira ou troque a chave na página da novela.").causedBy(e);
            }
            throw (e.getStatusCode().value() == 422 ? moderated() : failed()).causedBy(e);
        } catch (RestClientException e) {
            log.warn("fal.ai falhou ao receber o pedido de vídeo: {}", e.getMessage());
            throw failed().causedBy(e);
        }
        if (started == null || !started.hasNonNull("status_url") || !started.hasNonNull("response_url")) {
            throw failed();
        }
        Job job = new Job(started.get("status_url").stringValue(), started.get("response_url").stringValue(),
                shot.apiKey());
        requireFalHost(job.statusUrl());
        requireFalHost(job.responseUrl());
        return job;
    }

    /** Sem quadro nem vídeo (Grátis): o pedido só com texto. */
    static boolean textOnly(Shot shot) {
        return shot.frame() == null && shot.video() == null;
    }

    /**
     * O modelo do pedido: só com texto, o text-to-video da mesma família do Seedance (o reference-to-video quer
     * imagem ou vídeo); os outros modelos (Kling) animam um quadro e não fazem vídeo só de texto.
     */
    String endpoint(Shot shot) {
        if (!textOnly(shot)) {
            return properties.model();
        }
        if (!properties.seedance() || !properties.model().endsWith("/reference-to-video")) {
            throw ApiException.unprocessable("novela_video_text_unavailable",
                    "O gerador de vídeo atual não faz vídeo só do texto. Fale com o suporte.");
        }
        return properties.model().substring(0, properties.model().length() - "reference-to-video".length())
                + "text-to-video";
    }

    /**
     * Seedance: o quadro e as referências vão em {@code image_urls} (o prompt cita {@code @Image1}…), vertical, com
     * som. Kling e os outros de imagem para vídeo: só o quadro, em {@code image_url}.
     */
    Map<String, Object> body(Shot shot) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("prompt", shot.prompt());
        if (properties.seedance() && shot.video() != null) {
            // Ajuste: o gerador edita o vídeo atual (duração e formato saem dele); as folhas seguram os rostos
            body.put("task", "editing");
            body.put("video_urls", List.of(shot.video()));
            if (shot.references() != null && !shot.references().isEmpty()) {
                body.put("image_urls", shot.references());
            }
            body.put("resolution", shot.resolution() != null ? shot.resolution() : properties.resolution());
            body.put("generate_audio", true);
            return body;
        }
        body.put("duration", String.valueOf(lengthOf(shot.seconds())));
        if (properties.seedance() && textOnly(shot)) {
            // Text-to-video: só o texto, vertical, com som (sem task nem image_urls)
            body.put("resolution", shot.resolution() != null ? shot.resolution() : properties.resolution());
            body.put("aspect_ratio", "9:16");
            body.put("generate_audio", true);
            return body;
        }
        if (properties.seedance()) {
            List<String> images = new ArrayList<>();
            images.add(shot.frame());
            images.addAll(shot.references() == null ? List.of() : shot.references());
            body.put("image_urls", images);
            body.put("task", "reference");
            body.put("resolution", shot.resolution() != null ? shot.resolution() : properties.resolution());
            body.put("aspect_ratio", "9:16");
            body.put("generate_audio", true);
        } else {
            body.put("image_url", shot.frame());
            body.put("negative_prompt", "blur, distort, low quality, text, watermark, nudity");
        }
        return body;
    }

    @Override
    public Check check(Job job) {
        requireFalHost(job.statusUrl());
        JsonNode status;
        try {
            status = http.get().uri(URI.create(job.statusUrl())).header("Authorization", "Key " + keyOf(job.apiKey()))
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("fal.ai: falha ao consultar o vídeo: {}", e.getMessage());
            return Check.waiting();
        }
        String state = status == null ? "" : status.path("status").stringValue("");
        if (!"COMPLETED".equals(state)) {
            return Check.waiting();
        }
        return result(job);
    }

    private Check result(Job job) {
        JsonNode result;
        try {
            requireFalHost(job.responseUrl());
            result = http.get().uri(URI.create(job.responseUrl())).header("Authorization", "Key " + keyOf(job.apiKey()))
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException e) {
            String detail = e.getResponseBodyAsString();
            log.warn("fal.ai: o vídeo falhou: {} {}", e.getStatusCode(), detail);
            boolean policy = e.getStatusCode().value() == 422 || detail.toLowerCase(Locale.ROOT).contains("content");
            return new Check(policy ? "moderated" : "failed", null, policy
                    ? "O filtro do gerador de vídeo recusou esta cena. Mude a descrição ou o quadro."
                    : "O gerador de vídeo falhou nesta cena. Tente de novo.");
        } catch (RestClientException e) {
            log.warn("fal.ai: falha ao buscar o vídeo: {}", e.getMessage());
            return Check.waiting();
        }
        String url = result == null ? "" : result.path("video").path("url").stringValue("");
        if (url.isBlank()) {
            return new Check("failed", null, "O gerador de vídeo não devolveu o vídeo. Tente de novo.");
        }
        requireFalHost(url);
        try {
            byte[] bytes = http.get().uri(URI.create(url)).retrieve().body(byte[].class);
            return bytes == null || bytes.length == 0
                    ? new Check("failed", null, "O vídeo veio vazio. Tente de novo.")
                    : new Check("ready", bytes, null);
        } catch (RestClientException e) {
            log.warn("fal.ai: falha ao baixar o vídeo: {}", e.getMessage());
            return Check.waiting();
        }
    }

    /** Só {@code fal.run}, {@code fal.ai} e {@code fal.media} (e subdomínios), por https. */
    static void requireFalHost(String url) {
        String host;
        try {
            URI uri = URI.create(url);
            host = "https".equals(uri.getScheme()) && uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        } catch (IllegalArgumentException e) {
            host = "";
        }
        boolean fal = "fal.run".equals(host) || host.endsWith(".fal.run") || "fal.ai".equals(host)
                || host.endsWith(".fal.ai") || "fal.media".equals(host) || host.endsWith(".fal.media");
        if (!fal) {
            throw failed();
        }
    }

    static ApiException moderated() {
        return ApiException.unprocessable("video_moderated",
                "O filtro do gerador de vídeo recusou esta cena; nada foi descontado. Mude a descrição ou o quadro.");
    }

    static ApiException failed() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "video_failed",
                "O gerador de vídeo não respondeu como esperado. Tente de novo em instantes; nada foi descontado.");
    }
}
