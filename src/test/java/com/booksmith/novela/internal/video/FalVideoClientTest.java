package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class FalVideoClientTest {

    private static final String MODEL = "fal-ai/kling-video/v2.1/standard/image-to-video";
    private static final String STATUS = "https://queue.fal.run/fal-ai/kling-video/requests/abc/status";
    private static final String RESPONSE = "https://queue.fal.run/fal-ai/kling-video/requests/abc";
    private static final String VIDEO = "https://v3.fal.media/files/cena.mp4";

    private MockRestServiceServer server;
    private FalVideoClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new FalVideoClient(builder, new VideoProperties("fal", "chave", MODEL, 5, null));
    }

    @Test
    void submitsTheFrameAndFollowsTheQueueUntilTheVideoIsDownloaded() {
        server.expect(requestTo("https://queue.fal.run/" + MODEL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Key chave"))
                .andExpect(jsonPath("$.duration").value("5"))
                .andExpect(jsonPath("$.image_url").value("data:image/jpeg;base64,AAA"))
                .andRespond(withSuccess("{\"request_id\":\"abc\",\"status_url\":\"" + STATUS + "\",\"response_url\":\""
                        + RESPONSE + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"IN_PROGRESS\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"COMPLETED\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(RESPONSE)).andRespond(withSuccess("{\"video\":{\"url\":\"" + VIDEO + "\"}}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(VIDEO)).andRespond(withSuccess(new byte[] {0, 0, 0, 24}, MediaType.APPLICATION_OCTET_STREAM));

        var job = client.submit(new VideoModel.Shot("Lia no farol.", "data:image/jpeg;base64,AAA", java.util.List.of()));
        assertThat(client.check(job).state()).isEqualTo("queued");
        var done = client.check(job);
        assertThat(done.state()).isEqualTo("ready");
        assertThat(done.bytes()).containsExactly(0, 0, 0, 24);
        server.verify();
    }

    @Test
    void aContentPolicyRefusalBecomesModerated() {
        var job = new VideoModel.Job(STATUS, RESPONSE);
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"COMPLETED\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(RESPONSE)).andRespond(withStatus(org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT)
                .body("{\"detail\":\"content policy violation\"}").contentType(MediaType.APPLICATION_JSON));
        assertThat(client.check(job).state()).isEqualTo("moderated");
    }

    @Test
    void seedanceGetsTheFrameAndTheReferencesVerticalWithSound() {
        var seedance = new FalVideoClient(RestClient.builder(),
                new VideoProperties("fal", "chave", VideoProperties.SEEDANCE, 5, "480p"));
        var body = seedance.body(new VideoModel.Shot("cena", "https://x/quadro.jpg", java.util.List.of("https://x/lia.jpg")));
        assertThat(seedance.usesReferences()).isTrue();
        assertThat(body).containsEntry("image_urls", java.util.List.of("https://x/quadro.jpg", "https://x/lia.jpg"))
                .containsEntry("aspect_ratio", "9:16").containsEntry("generate_audio", true)
                .containsEntry("resolution", "480p").containsEntry("task", "reference").doesNotContainKey("image_url");
        assertThat(client.usesReferences()).isFalse();
        assertThat(client.body(new VideoModel.Shot("cena", "q", java.util.List.of()))).containsEntry("image_url", "q")
                .doesNotContainKey("image_urls");
    }

    @Test
    void onlyFalAddressesAreFollowed() {
        FalVideoClient.requireFalHost("https://queue.fal.run/x");
        FalVideoClient.requireFalHost("https://v3.fal.media/files/a.mp4");
        assertThatThrownBy(() -> FalVideoClient.requireFalHost("https://evil.example.com/fal.run"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> FalVideoClient.requireFalHost("http://queue.fal.run/x")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> FalVideoClient.requireFalHost("https://fal.run.evil.com/x")).isInstanceOf(ApiException.class);
    }

    @Test
    void withoutAKeyTheVideoIsOff() {
        assertThat(new VideoProperties("fal", "", null, 0, null).effectiveProvider()).isEqualTo("off");
        assertThat(new VideoProperties("fal", null, null, 0, null).model()).isEqualTo(VideoProperties.SEEDANCE);
        assertThat(new VideoProperties("fal", null, null, 0, null).resolution()).isEqualTo("720p");
    }
}
