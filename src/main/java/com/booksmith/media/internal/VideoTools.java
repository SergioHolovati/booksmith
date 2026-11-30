package com.booksmith.media.internal;

import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * O ffmpeg do contêiner isolado {@code videotools} (ver {@code docker/videotools/server.py}): quadros de um vídeo,
 * para a moderação, e a montagem de várias cenas num filme só, com a narração em legenda. A API nunca roda o ffmpeg:
 * o vídeo vem de fora (o gerador de vídeo) e o ffmpeg lê muitos formatos.
 */
@Slf4j
@Component
class VideoTools {

    /** Até onde a montagem pode ir: 12 cenas de até 10 segundos, recodificadas com 1,5 CPU. */
    private static final Duration FILM_TIMEOUT = Duration.ofMinutes(5);

    private final String url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    VideoTools(@Value("${booksmith.media.videotools-url:}") String url) {
        this.url = url == null || url.isBlank() ? null : url.replaceAll("/+$", "");
    }

    boolean configured() {
        return url != null;
    }

    /** Uma cena para o filme: o MP4 e a narração (vira legenda; pode ser vazia). */
    record Clip(byte[] mp4, String caption) {
    }

    /**
     * Um quadro por segundo (até 12), em JPEG.
     *
     * @throws ApiException 503 {@code video_check_unavailable} se o serviço não responde (tentar de novo depois);
     *                      422 {@code video_unreadable} se o ffmpeg não lê o vídeo
     */
    List<byte[]> frames(byte[] mp4) {
        requireConfigured();
        HttpResponse<byte[]> response = send(HttpRequest.newBuilder(URI.create(url + "/frames"))
                .timeout(Duration.ofSeconds(90)).header("Content-Type", "video/mp4")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mp4)).build());
        if (response.statusCode() == 422 || response.statusCode() == 400) {
            throw ApiException.unprocessable("video_unreadable", "O vídeo veio num formato que não dá para ler.");
        }
        if (response.statusCode() != 200) {
            log.warn("videotools: quadros responderam {}", response.statusCode());
            throw unavailable();
        }
        List<byte[]> frames = new ArrayList<>();
        JsonNode root = json.readTree(response.body());
        for (JsonNode frame : root.path("frames")) {
            frames.add(Base64.getDecoder().decode(frame.stringValue("")));
        }
        return frames;
    }

    /**
     * As cenas num MP4 só (vertical 720 × 1280, a narração de cada uma em legenda).
     *
     * @throws ApiException 503 {@code video_tools_unavailable}; 502 {@code film_failed}
     */
    byte[] film(List<Clip> clips) {
        requireConfigured();
        List<Map<String, String>> scenes = new ArrayList<>();
        for (Clip clip : clips) {
            Map<String, String> scene = new LinkedHashMap<>();
            scene.put("video", Base64.getEncoder().encodeToString(clip.mp4()));
            scene.put("caption", clip.caption() == null ? "" : clip.caption());
            scenes.add(scene);
        }
        byte[] body = json.writeValueAsBytes(Map.of("scenes", scenes));
        long start = System.nanoTime();
        HttpResponse<byte[]> response = send(HttpRequest.newBuilder(URI.create(url + "/episode"))
                .timeout(FILM_TIMEOUT).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build());
        if (response.statusCode() != 200) {
            log.warn("videotools: montagem respondeu {}: {}", response.statusCode(),
                    new String(response.body(), StandardCharsets.UTF_8));
            throw new ApiException(HttpStatus.BAD_GATEWAY, "film_failed",
                    "Não deu para montar o filme agora. Tente de novo; se continuar, fale com o suporte.");
        }
        log.info("Filme montado com {} cenas em {} ms ({} KB)", clips.size(), (System.nanoTime() - start) / 1_000_000,
                response.body().length / 1024);
        return response.body();
    }

    private void requireConfigured() {
        if (url == null) {
            throw unavailable();
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            log.warn("videotools ({}) não respondeu: {}", url, e.getMessage());
            throw unavailable().causedBy(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable().causedBy(e);
        }
    }

    static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "video_tools_unavailable",
                "O serviço de vídeo está indisponível agora. Tente de novo em instantes.");
    }
}
