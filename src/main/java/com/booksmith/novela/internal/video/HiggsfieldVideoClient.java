package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Seedance 2.5 pela API do Higgsfield ({@code api.higgsfield.ai}), o segundo gerador da novela: mesmo modelo do fal.ai,
 * cobrado por segundo e mais barato. O pedido vai para {@code /bytedance/seedance-2.5/reference-to-video} (ou
 * {@code /video-edit} no ajuste), o POST devolve o {@code status_url} e o status traz {@code video.url} quando fica
 * {@code completed}; {@code nsfw} é a moderação deles (não cobra).
 * <p>
 * O Higgsfield só aceita mídia por URL pública. O nosso bucket é fechado, então o quadro, as folhas e o vídeo a ajustar
 * sobem antes pelo upload assinado deles ({@code /files/generate-upload-url} e um PUT), que guarda por pouco tempo.
 * As chaves ficam só no servidor; a do autor (fal.ai) não vale aqui: é sempre a conta do Booksmith.
 */
@Slf4j
class HiggsfieldVideoClient implements VideoModel {

    static final String BASE = "https://api.higgsfield.ai";
    static final String REFERENCE = "/bytedance/seedance-2.5/reference-to-video";
    static final String EDIT = "/bytedance/seedance-2.5/video-edit";

    private final RestClient http;
    private final HiggsfieldProperties properties;
    private final int seconds;

    HiggsfieldVideoClient(HiggsfieldProperties properties, int seconds) {
        this(RestClient.builder().requestFactory(FalVideoClient.timeouts()), properties, seconds);
    }

    HiggsfieldVideoClient(RestClient.Builder builder, HiggsfieldProperties properties, int seconds) {
        this.http = builder.build();
        this.properties = properties;
        this.seconds = seconds <= 0 ? 5 : seconds;
    }

    @Override
    public boolean usesReferences() {
        return true;
    }

    @Override
    public boolean canContinue() {
        return true;
    }

    @Override
    public String provider() {
        return "higgsfield";
    }

    @Override
    public String model() {
        return "bytedance/seedance-2.5" + REFERENCE.substring(REFERENCE.lastIndexOf('/'));
    }

    @Override
    public int seconds() {
        return seconds;
    }

    private String auth() {
        return "Key " + properties.keyId() + ":" + properties.keySecret();
    }

    @Override
    public Job submit(Shot shot) {
        String path = shot.video() == null ? REFERENCE : EDIT;
        Map<String, Object> body = body(shot, this::upload);
        JsonNode started;
        try {
            started = http.post().uri(BASE + path).header("Authorization", auth())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException e) {
            log.warn("Higgsfield recusou o pedido de vídeo: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw refusal(e.getStatusCode().value()).causedBy(e);
        } catch (HttpServerErrorException e) {
            log.warn("Higgsfield falhou ao receber o pedido de vídeo: {}", e.getStatusCode());
            throw busy().causedBy(e);
        } catch (RestClientException e) {
            log.warn("Higgsfield falhou ao receber o pedido de vídeo: {}", e.getMessage());
            throw FalVideoClient.failed().causedBy(e);
        }
        String statusUrl = started == null ? "" : started.path("status_url").stringValue("");
        if (statusUrl.isBlank()) {
            throw FalVideoClient.failed();
        }
        requireApiHost(statusUrl);
        return new Job(statusUrl, statusUrl);
    }

    /** O erro certo para o que o Higgsfield respondeu ao pedido. */
    static ApiException refusal(int status) {
        return switch (status) {
            case 403 -> VideoModel.noCredit();
            case 429, 423 -> busy();
            case 400 -> FalVideoClient.moderated();
            default -> FalVideoClient.failed();
        };
    }

    static ApiException busy() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "video_busy",
                "O Higgsfield está com a fila cheia agora. Tente de novo em alguns minutos; nada foi descontado.");
    }

    /**
     * Cena nova: o quadro e as folhas em {@code image_urls} (o quadro é {@code @Image1}), vertical, com som. Ajuste: o
     * vídeo atual em {@code video_url} e as folhas; a duração sai do vídeo.
     *
     * @param upload transforma uma referência nossa (data URL) numa URL pública
     */
    Map<String, Object> body(Shot shot, java.util.function.UnaryOperator<String> upload) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("prompt", shot.prompt());
        List<String> images = new ArrayList<>();
        if (shot.video() == null && shot.frame() != null) {
            images.add(upload.apply(shot.frame()));
        }
        for (String reference : shot.references() == null ? List.<String>of() : shot.references()) {
            images.add(upload.apply(reference));
        }
        if (shot.video() != null) {
            body.put("video_url", upload.apply(shot.video()));
            if (!images.isEmpty()) {
                body.put("image_urls", images);
            }
        } else {
            body.put("image_urls", images);
            if (shot.previous() != null) {
                // Continuidade: o vídeo da cena anterior (@Video1) e a cena continua dele
                body.put("video_urls", List.of(upload.apply(shot.previous())));
            }
            body.put("duration", lengthOf(shot.seconds()));
            body.put("aspect_ratio", "9:16");
        }
        body.put("resolution", shot.resolution() != null ? shot.resolution() : properties.resolution());
        body.put("generate_audio", true);
        return body;
    }

    /** Uma URL https passa como está; a data URL sobe pelo upload assinado do Higgsfield. */
    String upload(String reference) {
        if (reference == null || !reference.startsWith("data:")) {
            return reference;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(reference.substring(reference.indexOf(',') + 1).strip());
        } catch (IllegalArgumentException e) {
            throw FalVideoClient.failed().causedBy(e);
        }
        String contentType = contentType(bytes);
        try {
            JsonNode slot = http.post().uri(BASE + "/files/generate-upload-url").header("Authorization", auth())
                    .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .body(Map.of("content_type", contentType)).retrieve().body(JsonNode.class);
            String uploadUrl = slot == null ? "" : slot.path("upload_url").stringValue("");
            String publicUrl = slot == null ? "" : slot.path("public_url").stringValue("");
            if (!uploadUrl.startsWith("https://") || !publicUrl.startsWith("https://")) {
                throw FalVideoClient.failed();
            }
            // Os cabeçalhos que o Higgsfield manda usar no PUT; as nossas chaves nunca vão para o armazenamento
            Map<String, String> headers = new LinkedHashMap<>();
            slot.path("upload_headers").properties().forEach(h -> headers.put(h.getKey(), h.getValue().stringValue("")));
            headers.putIfAbsent("Content-Type", contentType);
            http.put().uri(URI.create(uploadUrl)).headers(h -> headers.forEach(h::set)).body(bytes).retrieve()
                    .toBodilessEntity();
            return publicUrl;
        } catch (HttpClientErrorException e) {
            log.warn("Higgsfield recusou o envio da referência: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw refusal(e.getStatusCode().value()).causedBy(e);
        } catch (RestClientException e) {
            log.warn("Higgsfield: falha ao enviar a referência: {}", e.getMessage());
            throw FalVideoClient.failed().causedBy(e);
        }
    }

    /** O tipo pelos primeiros bytes (a data URL do quadro diz jpeg mesmo quando a imagem é png ou webp). */
    static String contentType(byte[] bytes) {
        if (bytes.length > 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
            return "video/mp4";
        }
        if (bytes.length > 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "image/png";
        }
        if (bytes.length > 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        return "image/jpeg";
    }

    @Override
    public Check check(Job job) {
        requireApiHost(job.statusUrl());
        JsonNode status;
        try {
            status = http.get().uri(URI.create(job.statusUrl())).header("Authorization", auth())
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("Higgsfield: falha ao consultar o vídeo: {}", e.getMessage());
            return Check.waiting();
        }
        String state = status == null ? "" : status.path("status").stringValue("");
        return switch (state) {
            case "completed" -> download(status.path("video").path("url").stringValue(""));
            case "nsfw" -> new Check("moderated", null,
                    "O filtro do gerador de vídeo recusou esta cena; nada foi descontado. Mude a descrição ou o quadro.");
            case "failed", "canceled" -> new Check("failed", null, "O gerador de vídeo falhou nesta cena. Tente de novo.");
            default -> Check.waiting();
        };
    }

    private Check download(String url) {
        if (url.isBlank()) {
            return new Check("failed", null, "O gerador de vídeo não devolveu o vídeo. Tente de novo.");
        }
        requirePublicHttps(url);
        try {
            byte[] bytes = http.get().uri(URI.create(url)).retrieve().body(byte[].class);
            return bytes == null || bytes.length == 0
                    ? new Check("failed", null, "O vídeo veio vazio. Tente de novo.")
                    : new Check("ready", bytes, null);
        } catch (RestClientException e) {
            log.warn("Higgsfield: falha ao baixar o vídeo: {}", e.getMessage());
            return Check.waiting();
        }
    }

    /** Consulta só na API do Higgsfield (é para lá que vai a nossa chave). */
    static void requireApiHost(String url) {
        if (!"api.higgsfield.ai".equals(host(url))) {
            throw FalVideoClient.failed();
        }
    }

    /**
     * O vídeo pronto vem do CDN deles (o endereço muda): só https, nunca um endereço da rede interna. A chave não vai
     * nesse pedido.
     */
    static void requirePublicHttps(String url) {
        String host = host(url);
        boolean internal = host.isEmpty() || "localhost".equals(host) || host.endsWith(".local")
                || host.endsWith(".internal") || host.matches("[0-9.]+") || host.contains(":");
        if (internal) {
            throw FalVideoClient.failed();
        }
    }

    private static String host(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
