package com.booksmith.media.internal;

import com.booksmith.media.internal.ImageModeration.Decision;
import com.booksmith.media.internal.ImageModeration.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class S3VideoStorageTest {

    @Test
    void anyBlockedFrameBlocksTheVideo() {
        Verdict worst = S3VideoStorage.worst(List.of(new Verdict(Decision.OK, 0.1),
                new Verdict(Decision.BLOCK, 0.99, "nudez"), new Verdict(Decision.REVIEW, 0.85, "violência")));
        assertThat(worst.decision()).isEqualTo(Decision.BLOCK);
    }

    @Test
    void nudityInDoubtAlreadyBlocksAGeneratedVideo() {
        Verdict worst = S3VideoStorage.worst(List.of(new Verdict(Decision.OK, 0.1),
                new Verdict(Decision.REVIEW, 0.82, "nudez")));
        assertThat(worst.decision()).isEqualTo(Decision.BLOCK);
        assertThat(worst.reason()).isEqualTo("nudez");
    }

    @Test
    void withOnlyAdultsNudityInDoubtGoesToTheTeamButClearNudityStillBlocks() {
        Verdict doubt = S3VideoStorage.worst(List.of(new Verdict(Decision.OK, 0.1),
                new Verdict(Decision.REVIEW, 0.82, "nudez")), true);
        assertThat(doubt.decision()).isEqualTo(Decision.REVIEW);
        Verdict clear = S3VideoStorage.worst(List.of(new Verdict(Decision.BLOCK, 0.98, "nudez")), true);
        assertThat(clear.decision()).isEqualTo(Decision.BLOCK);
    }

    @Test
    void violenceGoesToReviewWithTheStrongestFrame() {
        Verdict worst = S3VideoStorage.worst(List.of(new Verdict(Decision.REVIEW, 0.81, "violência"),
                new Verdict(Decision.REVIEW, 0.93, "ódio"), new Verdict(Decision.OK, 0.2)));
        assertThat(worst.decision()).isEqualTo(Decision.REVIEW);
        assertThat(worst.reason()).isEqualTo("ódio");
    }

    @Test
    void cleanFramesPass() {
        Verdict worst = S3VideoStorage.worst(List.of(new Verdict(Decision.OK, 0.1), new Verdict(Decision.OK, 0.3)));
        assertThat(worst.decision()).isEqualTo(Decision.OK);
        assertThat(worst.score()).isEqualTo(0.3);
    }

    @Test
    void onlyMp4IsAccepted() {
        assertThat(S3VideoStorage.isMp4("....ftypisom".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).isTrue();
        assertThat(S3VideoStorage.isMp4("<html>hello</html>".getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
                .isFalse();
    }
}
