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

    private final RestClient http;
    private final VideoProperties properties;

    FalVideoClient(VideoProperties properties) {
        this(RestClient.builder().requestFactory(timeouts()), properties);
    }

    FalVideoClient(RestClient.Builder builder, VideoProperties properties) {
        this.http = builder.build();
        this.properties = properties;
    }

    private static SimpleClientHttpRequestFactory timeouts() {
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

    @Override
    public boolean usesReferences() {
        return properties.seedance();
    }

    @Override
    public Job submit(Shot shot) {
        Map<String, Object> body = body(shot);
        JsonNode started;
        try {
            started = http.post().uri("https://queue.fal.run/" + properties.model())
                    .header("Authorization", "Key " + properties.apiKey())
                    .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException e) {
            log.warn("fal.ai recusou o pedido de vídeo: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw (e.getStatusCode().value() == 422 ? moderated() : failed()).causedBy(e);
        } catch (RestClientException e) {
            log.warn("fal.ai falhou ao receber o pedido de vídeo: {}", e.getMessage());
            throw failed().causedBy(e);
        }
        if (started == null || !started.hasNonNull("status_url") || !started.hasNonNull("response_url")) {
            throw failed();
        }
        Job job = new Job(started.get("status_url").stringValue(), started.get("response_url").stringValue());
        requireFalHost(job.statusUrl());
        requireFalHost(job.responseUrl());
        return job;
    }

    /**
     * Seedance: o quadro e as referências vão em {@code image_urls} (o prompt cita {@code @Image1}…), vertical, com
     * som. Kling e os outros de imagem para vídeo: só o quadro, em {@code image_url}.
     */
    Map<String, Object> body(Shot shot) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("prompt", shot.prompt());
        body.put("duration", String.valueOf(properties.seconds()));
        if (properties.seedance()) {
            List<String> images = new ArrayList<>();
            images.add(shot.frame());
            images.addAll(shot.references() == null ? List.of() : shot.references());
            body.put("image_urls", images);
            body.put("task", "reference");
            body.put("resolution", properties.resolution());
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
            status = http.get().uri(URI.create(job.statusUrl())).header("Authorization", "Key " + properties.apiKey())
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
            result = http.get().uri(URI.create(job.responseUrl())).header("Authorization", "Key " + properties.apiKey())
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
