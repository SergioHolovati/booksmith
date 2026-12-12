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

    private final MutableClock clock = new MutableClock();
    private MockRestServiceServer server;
    private FalVideoClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new FalVideoClient(builder, new VideoProperties("fal", "chave", MODEL, 5, null, null, null, null), clock);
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
                new VideoProperties("fal", "chave", VideoProperties.SEEDANCE, 5, "480p", null, null, null), clock);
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
    void eachSceneAsksItsOwnLengthAndKlingGetsTheClosestItMakes() {
        var seedance = new FalVideoClient(RestClient.builder(),
                new VideoProperties("fal", "chave", VideoProperties.SEEDANCE, 5, "480p", null, null, null), clock);
        var longer = new VideoModel.Shot("cena", "q", java.util.List.of(), null, null, null, 15);
        assertThat(seedance.body(longer)).containsEntry("duration", "15");
        assertThat(seedance.body(new VideoModel.Shot("cena", "q", java.util.List.of()))).containsEntry("duration", "5");
        assertThat(client.lengthOf(15)).isEqualTo(10);
        assertThat(client.lengthOf(5)).isEqualTo(5);
        assertThat(client.lengthOf(0)).isEqualTo(5);
    }

    @Test
    void seedanceAdjustsTheCurrentVideoWithTheSheetsAndKeepsItsLength() {
        var seedance = new FalVideoClient(RestClient.builder(),
                new VideoProperties("fal", "chave", VideoProperties.SEEDANCE, 5, "720p", null, null, null), clock);
        var body = seedance.body(new VideoModel.Shot("Edit @Video1.", null, java.util.List.of("data:image/jpeg;base64,AA"),
                null, "data:video/mp4;base64,BB"));
        assertThat(seedance.canEdit()).isTrue();
        assertThat(body).containsEntry("task", "editing")
                .containsEntry("video_urls", java.util.List.of("data:video/mp4;base64,BB"))
                .containsEntry("image_urls", java.util.List.of("data:image/jpeg;base64,AA"))
                .containsEntry("generate_audio", true)
                // a duração e o formato saem do vídeo atual
                .doesNotContainKey("duration").doesNotContainKey("aspect_ratio");
        assertThat(client.canEdit()).isFalse();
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
        assertThat(new VideoProperties("fal", "", null, 0, null, null, null, null).effectiveProvider()).isEqualTo("off");
        assertThat(new VideoProperties("fal", null, null, 0, null, null, null, null).model()).isEqualTo(VideoProperties.SEEDANCE);
        assertThat(new VideoProperties("fal", null, null, 0, null, null, null, null).resolution()).isEqualTo("720p");
    }

    @Test
    void aRefusalForLackOfCreditPausesVideosForAWhile() {
        server.expect(requestTo("https://queue.fal.run/" + MODEL)).andRespond(
                withStatus(org.springframework.http.HttpStatus.FORBIDDEN)
                        .body("{\"detail\":\"User is locked. Reason: Exhausted balance.\"}")
                        .contentType(MediaType.APPLICATION_JSON));
        assertThat(client.outOfCredit()).isFalse();
        assertThatThrownBy(() -> client.submit(new VideoModel.Shot("x", "q", java.util.List.of())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("video_paused"));
        assertThat(client.outOfCredit()).isTrue();
        clock.advance(FalVideoClient.REFUSED_PAUSE.plusSeconds(1));
        assertThat(client.outOfCredit()).isFalse();
    }

    @Test
    void withTheBillingKeyALowBalancePausesAndARechargeReleases() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer billing = MockRestServiceServer.bindTo(builder).build();
        var checked = new FalVideoClient(builder,
                new VideoProperties("fal", "chave", MODEL, 5, null, "leitura", 3.0, null), clock);
        String url = "https://api.fal.ai/v1/account/billing?expand=credits";
        billing.expect(requestTo(url)).andExpect(header("Authorization", "Key leitura")).andRespond(withSuccess(
                "{\"username\":\"u\",\"credits\":{\"current_balance\":-8.0,\"currency\":\"USD\"}}",
                MediaType.APPLICATION_JSON));
        billing.expect(requestTo(url)).andRespond(withSuccess(
                "{\"username\":\"u\",\"credits\":{\"current_balance\":50.0,\"currency\":\"USD\"}}",
                MediaType.APPLICATION_JSON));
        assertThat(checked.outOfCredit()).isTrue();
        assertThat(checked.outOfCredit()).isTrue(); // guardado: não consulta de novo
        clock.advance(FalVideoClient.BALANCE_TTL.plusSeconds(1));
        assertThat(checked.outOfCredit()).isFalse();
        billing.verify();
    }

    @Test
    void aFailedBalanceCheckDoesNotBlock() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer billing = MockRestServiceServer.bindTo(builder).build();
        var checked = new FalVideoClient(builder,
                new VideoProperties("fal", "chave", MODEL, 5, null, "leitura", null, null), clock);
        billing.expect(requestTo("https://api.fal.ai/v1/account/billing?expand=credits"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThat(checked.outOfCredit()).isFalse();
    }

    @Test
    void theAuthorsKeyIsCheckedForFreeAndUsedForTheirVideo() {
        String probe = "https://queue.fal.run/fal-ai/fast-sdxl/requests/00000000-0000-0000-0000-000000000000/status";
        server.expect(requestTo(probe)).andExpect(header("Authorization", "Key boa"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.NOT_FOUND));
        server.expect(requestTo(probe)).andRespond(withStatus(org.springframework.http.HttpStatus.UNAUTHORIZED));

        server.expect(requestTo("https://queue.fal.run/" + MODEL)).andExpect(header("Authorization", "Key do-autor"))
                .andRespond(withSuccess("{\"status_url\":\"" + STATUS + "\",\"response_url\":\"" + RESPONSE + "\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(STATUS)).andExpect(header("Authorization", "Key do-autor"))
                .andRespond(withSuccess("{\"status\":\"IN_QUEUE\"}", MediaType.APPLICATION_JSON));
        assertThat(client.verifyKey("boa")).isEqualTo(VideoModel.KeyCheck.VALID);
        assertThat(client.verifyKey("ruim")).isEqualTo(VideoModel.KeyCheck.INVALID);
        var job = client.submit(new VideoModel.Shot("x", "q", java.util.List.of(), "do-autor"));
        assertThat(job.apiKey()).isEqualTo("do-autor");
        assertThat(client.check(job).state()).isEqualTo("queued");
        server.verify();
    }

    @Test
    void anAuthorWithoutCreditGetsTheirOwnMessageAndOthersAreNotPaused() {
        server.expect(requestTo("https://queue.fal.run/" + MODEL)).andRespond(
                withStatus(org.springframework.http.HttpStatus.FORBIDDEN)
                        .body("{\"detail\":\"User is locked. Reason: Exhausted balance.\"}")
                        .contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.submit(new VideoModel.Shot("x", "q", java.util.List.of(), "do-autor")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("video_own_credit"));
        assertThat(client.outOfCredit("do-autor")).isTrue();
        assertThat(client.outOfCredit()).isFalse(); // a conta do Booksmith segue
    }

    /** Relógio que o teste avança. */
    @Test
    void withoutFrameTheSeedanceRequestGoesToTextToVideoWithoutImages() {
        var seedance = new FalVideoClient(RestClient.builder(),
                new VideoProperties("fal", "chave", VideoProperties.SEEDANCE, 5, "720p", null, null, null), clock);
        var text = new VideoModel.Shot("cena", null, java.util.List.of(), null, null, null, 5, "720p");
        assertThat(seedance.endpoint(text)).isEqualTo("bytedance/seedance-2.5/us/text-to-video");
        assertThat(seedance.body(text)).containsEntry("prompt", "cena").containsEntry("duration", "5")
                .containsEntry("resolution", "720p").containsEntry("aspect_ratio", "9:16")
                .containsEntry("generate_audio", true).doesNotContainKeys("image_urls", "task", "image_url");
        var framed = new VideoModel.Shot("cena", "https://x/quadro.jpg", java.util.List.of());
        assertThat(seedance.endpoint(framed)).isEqualTo(VideoProperties.SEEDANCE);
    }

    @Test
    void aModelThatOnlyAnimatesAFrameRefusesTheTextOnlyVideo() {
        var text = new VideoModel.Shot("cena", null, java.util.List.of(), null, null, null, 5);
        assertThatThrownBy(() -> client.endpoint(text)).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode()).isEqualTo("novela_video_text_unavailable");
    }

    static final class MutableClock extends java.time.Clock {
        private java.time.Instant now = java.time.Instant.parse("2026-11-30T12:00:00Z");

        void advance(java.time.Duration by) {
            now = now.plus(by);
        }

        @Override
        public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override
        public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public java.time.Instant instant() {
            return now;
        }
    }
}
