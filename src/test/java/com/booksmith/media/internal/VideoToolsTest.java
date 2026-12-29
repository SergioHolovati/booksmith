package com.booksmith.media.internal;

import com.booksmith.common.error.ApiException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VideoToolsTest {

    private HttpServer server;

    private String serve(int status, String contentType, byte[] body, AtomicReference<String> received) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (received != null) {
                received.set(exchange.getRequestURI().getPath() + " "
                        + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void framesComeBackDecoded() throws IOException {
        String url = serve(200, "application/json", "{\"frames\":[\"AQID\",\"BAU=\"]}".getBytes(StandardCharsets.UTF_8),
                null);
        List<byte[]> frames = new VideoTools(url).frames(new byte[]{1});
        assertThat(frames).hasSize(2);
        assertThat(frames.getFirst()).containsExactly(1, 2, 3);
    }

    @Test
    void anUnreadableVideoIsNotTheSameAsTheServiceBeingDown() throws IOException {
        String url = serve(422, "application/json", "{\"error\":\"unreadable\"}".getBytes(StandardCharsets.UTF_8), null);
        assertThatThrownBy(() -> new VideoTools(url).frames(new byte[]{1}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("video_unreadable"));
    }

    @Test
    void withoutTheServiceNothingRunsAndTheCallerCanRetry() {
        VideoTools tools = new VideoTools("");
        assertThat(tools.configured()).isFalse();
        assertThatThrownBy(() -> tools.frames(new byte[]{1}))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("video_tools_unavailable"));
    }

    /** O montador de mentira: guarda cada pedido (método, caminho e tamanho do corpo) e responde a montagem. */
    private String montador(int renderStatus, List<String> calls) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            calls.add(method + " " + path + (method.equals("POST") && path.endsWith("/render")
                    ? " " + new String(body, StandardCharsets.UTF_8) : body.length > 0 ? " " + body.length : ""));
            int status = 200;
            byte[] reply = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            if (method.equals("POST") && path.equals("/films")) {
                reply = "{\"id\":\"abc\"}".getBytes(StandardCharsets.UTF_8);
            } else if (path.endsWith("/render")) {
                status = renderStatus;
            } else if (method.equals("GET")) {
                reply = "xxxxftypisom".getBytes(StandardCharsets.US_ASCII);
            }
            exchange.sendResponseHeaders(status, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @Test
    void theFilmGoesSceneBySceneFromFilesAndComesBackIntoAFile(@TempDir Path dir) throws IOException {
        List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        String url = montador(200, calls);
        Path first = Files.write(dir.resolve("a.mp4"), new byte[]{1, 2});
        Path second = Files.write(dir.resolve("b.mp4"), new byte[]{3});
        Path out = dir.resolve("filme.mp4");

        long size = new VideoTools(url).film(List.of(new VideoTools.Clip(first, "— Mais um dia."),
                new VideoTools.Clip(second, null)), out);

        assertThat(size).isEqualTo(12);
        assertThat(Files.readAllBytes(out)).startsWith("xxxxftyp".getBytes(StandardCharsets.US_ASCII));
        assertThat(calls).containsExactly("POST /films", "PUT /films/abc/scenes/0 2", "PUT /films/abc/scenes/1 1",
                "POST /films/abc/render {\"captions\":[\"— Mais um dia.\",\"\"],\"finish\":\"none\"}", "GET /films/abc",
                "DELETE /films/abc");
    }

    @Test
    void aFailedFilmStillClosesTheWorkOnTheOtherSide(@TempDir Path dir) throws IOException {
        List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        String url = montador(500, calls);
        Path scene = Files.write(dir.resolve("a.mp4"), new byte[]{1});

        assertThatThrownBy(() -> new VideoTools(url).film(List.of(new VideoTools.Clip(scene, "")),
                dir.resolve("filme.mp4")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("film_failed"));
        assertThat(calls).last().isEqualTo("DELETE /films/abc");
    }

    @Test
    void aBusyMontadorMeansTryAgainLater(@TempDir Path dir) throws IOException {
        String url = serve(429, "application/json", "{\"error\":\"busy\"}".getBytes(StandardCharsets.UTF_8), null);
        assertThatThrownBy(() -> new VideoTools(url).film(List.of(), dir.resolve("filme.mp4")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("video_tools_unavailable"));
    }
}
