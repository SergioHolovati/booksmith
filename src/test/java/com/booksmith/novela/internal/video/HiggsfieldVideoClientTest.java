package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HiggsfieldVideoClientTest {

    private static final String STATUS = "https://api.higgsfield.ai/requests/abc/status";
    private static final String VIDEO = "https://cdn.higgsfield.ai/out/cena.mp4";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13};

    private MockRestServiceServer server;
    private HiggsfieldVideoClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HiggsfieldVideoClient(builder,
                new HiggsfieldProperties("higgsfield", "id", "segredo", "720p", 0.27), 5);
    }

    @Test
    void uploadsOurFrameAndSendsTheSceneThenDownloadsTheReadyVideo() {
        String frame = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(PNG);
        server.expect(requestTo(HiggsfieldVideoClient.BASE + "/files/generate-upload-url"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Key id:segredo"))
                .andExpect(jsonPath("$.content_type").value("image/png"))
                .andRespond(withSuccess("{\"upload_url\":\"https://up.higgsfield.ai/put/1\",\"public_url\":"
                        + "\"https://files.higgsfield.ai/1.png\",\"upload_headers\":{\"x-amz-acl\":\"private\"}}",
                        MediaType.APPLICATION_JSON));
        // A nossa chave não vai para o armazenamento deles
        server.expect(requestTo("https://up.higgsfield.ai/put/1")).andExpect(method(HttpMethod.PUT))
                .andExpect(headerDoesNotExist("Authorization")).andExpect(header("x-amz-acl", "private"))
                .andExpect(header("Content-Type", "image/png")).andExpect(content().bytes(PNG))
                .andRespond(withSuccess());
        server.expect(requestTo(HiggsfieldVideoClient.BASE + HiggsfieldVideoClient.REFERENCE))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Key id:segredo"))
                .andExpect(jsonPath("$.image_urls[0]").value("https://files.higgsfield.ai/1.png"))
                .andExpect(jsonPath("$.image_urls[1]").value("https://x/lia.jpg"))
                .andExpect(jsonPath("$.duration").value(5)).andExpect(jsonPath("$.aspect_ratio").value("9:16"))
                .andExpect(jsonPath("$.resolution").value("720p")).andExpect(jsonPath("$.generate_audio").value(true))
                .andRespond(withSuccess("{\"status_url\":\"" + STATUS + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"in_progress\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"completed\",\"video\":{\"url\":\""
                + VIDEO + "\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(VIDEO)).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(new byte[] {0, 0, 0, 24}, MediaType.APPLICATION_OCTET_STREAM));

        var job = client.submit(new VideoModel.Shot("Lia no farol, @Image1.", frame, List.of("https://x/lia.jpg")));
        assertThat(client.check(job).state()).isEqualTo("queued");
        var done = client.check(job);
        assertThat(done.state()).isEqualTo("ready");
        assertThat(done.bytes()).containsExactly(0, 0, 0, 24);
        server.verify();
    }

    @Test
    void theAdjustmentSendsTheCurrentVideoWithoutDurationOrAspect() {
        var body = client.body(new VideoModel.Shot("Edit @Video1.", null, List.of("https://x/lia.jpg"), null,
                "https://x/atual.mp4"), r -> r);
        assertThat(body).containsEntry("video_url", "https://x/atual.mp4")
                .containsEntry("image_urls", List.of("https://x/lia.jpg"))
                .doesNotContainKey("duration").doesNotContainKey("aspect_ratio");
        assertThat(client.canEdit()).isTrue();
    }

    @Test
    void continuingSendsThePreviousSceneAsAVideoReference() {
        var body = client.body(new VideoModel.Shot("CONTINUITY: @Video1", "https://x/q.jpg", List.of(), null, null,
                "https://x/anterior.mp4"), r -> r);
        assertThat(body).containsEntry("video_urls", List.of("https://x/anterior.mp4")).containsEntry("duration", 5)
                .doesNotContainKey("video_url");
        assertThat(client.canContinue()).isTrue();
    }

    @Test
    void theirModerationAndFailuresMapToOurStates() {
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"nsfw\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andRespond(withSuccess("{\"status\":\"failed\"}", MediaType.APPLICATION_JSON));
        var job = new VideoModel.Job(STATUS, STATUS);
        assertThat(client.check(job).state()).isEqualTo("moderated");
        assertThat(client.check(job).state()).isEqualTo("failed");
    }

    @Test
    void noBalanceAndAFullQueueAreClearToTheAuthor() {
        server.expect(requestTo(HiggsfieldVideoClient.BASE + HiggsfieldVideoClient.REFERENCE))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> client.submit(new VideoModel.Shot("cena", "https://x/q.jpg", List.of())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("video_paused"));
        assertThat(HiggsfieldVideoClient.refusal(429).getCode()).isEqualTo("video_busy");
        assertThat(HiggsfieldVideoClient.refusal(400).getCode()).isEqualTo(FalVideoClient.moderated().getCode());
    }

    @Test
    void ourKeyOnlyGoesToTheirApiAndTheVideoNeverComesFromTheInternalNetwork() {
        assertThatThrownBy(() -> client.check(new VideoModel.Job("https://evil.example/status", "x")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> HiggsfieldVideoClient.requirePublicHttps("https://169.254.169.254/latest"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> HiggsfieldVideoClient.requirePublicHttps("http://cdn.higgsfield.ai/x.mp4"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> HiggsfieldVideoClient.requirePublicHttps("https://localhost/x.mp4"))
                .isInstanceOf(ApiException.class);
        HiggsfieldVideoClient.requirePublicHttps(VIDEO);
    }

    @Test
    void recognisesTheFileTypeByItsBytes() {
        assertThat(HiggsfieldVideoClient.contentType(PNG)).isEqualTo("image/png");
        assertThat(HiggsfieldVideoClient.contentType(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0}))
                .isEqualTo("video/mp4");
        assertThat(HiggsfieldVideoClient.contentType(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})).isEqualTo("image/jpeg");
    }

    @Test
    void withoutKeysTheSecondGeneratorStaysOff() {
        assertThat(new HiggsfieldProperties("higgsfield", "", "", null, null).effectiveProvider()).isEqualTo("off");
        assertThat(new HiggsfieldProperties("fake", null, null, null, null).effectiveProvider()).isEqualTo("fake");
    }
}
