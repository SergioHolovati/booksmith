package com.booksmith.media.internal;

import com.booksmith.common.error.ApiException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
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

    @Test
    void theFilmSendsEachSceneWithItsCaption() throws IOException {
        AtomicReference<String> received = new AtomicReference<>();
        String url = serve(200, "video/mp4", "xxxxftypisom".getBytes(StandardCharsets.US_ASCII), received);
        byte[] film = new VideoTools(url).film(List.of(new VideoTools.Clip(new byte[]{1, 2}, "— Mais um dia."),
                new VideoTools.Clip(new byte[]{3}, null)));
        assertThat(film).hasSize(12);
        assertThat(received.get()).startsWith("/episode ").contains("\"video\":\"AQI=\"", "Mais um dia", "\"caption\":\"\"");
    }
}
