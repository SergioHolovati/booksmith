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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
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

    /** Uma cena para o filme: o MP4 (já num arquivo) e a narração (vira legenda; pode ser vazia). */
    record Clip(Path mp4, String caption) {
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
     * O último quadro do vídeo, em JPEG (até 720 de largura); vazio se o ffmpeg não leu o vídeo.
     *
     * @throws ApiException 503 {@code video_tools_unavailable} se o serviço não responde
     */
    java.util.Optional<byte[]> lastFrame(byte[] mp4) {
        requireConfigured();
        HttpResponse<byte[]> response = send(HttpRequest.newBuilder(URI.create(url + "/last-frame"))
                .timeout(Duration.ofSeconds(60)).header("Content-Type", "video/mp4")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mp4)).build());
        if (response.statusCode() == 422 || response.statusCode() == 400) {
            return java.util.Optional.empty();
        }
        if (response.statusCode() != 200) {
            log.warn("videotools: último quadro respondeu {}", response.statusCode());
            throw unavailable();
        }
        String frame = json.readTree(response.body()).path("frame").stringValue("");
        return frame.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(Base64.getDecoder().decode(frame));
    }

    /**
     * As cenas num MP4 só (vertical 720 × 1280, a narração de cada uma em legenda), gravado em {@code out}. Tudo vai e
     * volta em arquivo, em pedaços: a API não segura o vídeo na memória (um filme de 12 cenas passa de 100 MB).
     *
     * @return o tamanho do filme, em bytes
     * @throws ApiException 503 {@code video_tools_unavailable} (também quando o montador está ocupado); 502
     *                      {@code film_failed}
     */
    long film(List<Clip> clips, Path out) {
        return film(clips, out, com.booksmith.media.api.VideoStorage.Finish.NONE);
    }

    /** Idem, com o acabamento (ver {@link com.booksmith.media.api.VideoStorage.Finish}). */
    long film(List<Clip> clips, Path out, com.booksmith.media.api.VideoStorage.Finish finish) {
        requireConfigured();
        HttpResponse<byte[]> opened = send(HttpRequest.newBuilder(URI.create(url + "/films"))
                .timeout(Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.noBody()).build());
        if (opened.statusCode() != 200) {
            log.warn("videotools: abrir a montagem respondeu {}", opened.statusCode());
            throw unavailable();
        }
        String film = url + "/films/" + json.readTree(opened.body()).path("id").stringValue("");
        long start = System.nanoTime();
        try {
            for (int i = 0; i < clips.size(); i++) {
                HttpResponse<byte[]> put = send(HttpRequest.newBuilder(URI.create(film + "/scenes/" + i))
                        .timeout(Duration.ofMinutes(1)).header("Content-Type", "video/mp4")
                        .PUT(file(clips.get(i).mp4())).build());
                if (put.statusCode() != 200) {
                    log.warn("videotools: a cena {} respondeu {}", i + 1, put.statusCode());
                    throw filmFailed();
                }
            }
            List<String> captions = clips.stream().map(c -> c.caption() == null ? "" : c.caption()).toList();
            HttpResponse<byte[]> rendered = send(HttpRequest.newBuilder(URI.create(film + "/render"))
                    .timeout(FILM_TIMEOUT).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(renderBody(captions, finish))))
                    .build());
            if (rendered.statusCode() != 200) {
                log.warn("videotools: montagem respondeu {}: {}", rendered.statusCode(),
                        new String(rendered.body(), StandardCharsets.UTF_8));
                throw filmFailed();
            }
            HttpResponse<Path> result = sendTo(HttpRequest.newBuilder(URI.create(film))
                    .timeout(Duration.ofMinutes(2)).GET().build(), out);
            if (result.statusCode() != 200) {
                throw filmFailed();
            }
            long size = size(out);
            log.info("Filme montado com {} cenas em {} ms ({} KB)", clips.size(),
                    (System.nanoTime() - start) / 1_000_000, size / 1024);
            return size;
        } finally {
            close(film);
        }
    }

    /** O pedido da montagem: as legendas e o acabamento, nessa ordem. */
    static Map<String, Object> renderBody(List<String> captions, com.booksmith.media.api.VideoStorage.Finish finish) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("captions", captions);
        body.put("finish", finish.name().toLowerCase(java.util.Locale.ROOT));
        return body;
    }

    /** A montagem some do montador (falha aqui só fica no log: ele apaga sozinho as esquecidas). */
    private void close(String film) {
        try {
            http.send(HttpRequest.newBuilder(URI.create(film)).timeout(Duration.ofSeconds(10)).DELETE().build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            log.warn("videotools: não deu para apagar a montagem: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpRequest.BodyPublisher file(Path path) {
        try {
            return HttpRequest.BodyPublishers.ofFile(path);
        } catch (java.io.FileNotFoundException e) {
            throw filmFailed().causedBy(e);
        }
    }

    private static long size(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            throw filmFailed().causedBy(e);
        }
    }

    static ApiException filmFailed() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "film_failed",
                "Não deu para montar o filme agora. Tente de novo; se continuar, fale com o suporte.");
    }

    private void requireConfigured() {
        if (url == null) {
            throw unavailable();
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        return send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<Path> sendTo(HttpRequest request, Path out) {
        return send(request, HttpResponse.BodyHandlers.ofFile(out));
    }

    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        try {
            return http.send(request, handler);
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
