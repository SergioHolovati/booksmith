package com.booksmith.novela.internal;

import com.booksmith.novela.internal.NovelaModel.Episode;
import com.booksmith.novela.internal.NovelaModel.Scene;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EpisodeVideosTest {

    private static Scene scene(int position, String videoState) {
        return new Scene(UUID.randomUUID(), position, "Cena " + position, null, List.of(), UUID.randomUUID(), "u", true,
                videoState, null, null, "sheets", null, null);
    }

    @Test
    void onlyScenesWithoutAVideoOnTheWayAreAskedAgain() {
        Scene none = scene(1, null);
        Scene failed = scene(2, "failed");
        Scene moderated = scene(3, "moderated");
        Episode episode = new Episode(UUID.randomUUID(), 1, "O farol", null, false, null, null,
                List.of(none, scene(4, "ready"), failed, scene(5, "queued"), moderated), false);
        assertThat(EpisodeVideos.missing(episode)).containsExactly(none, failed, moderated);
    }

    @Test
    void theFilmIsNamedAfterTheEpisodeInAnyLanguage() {
        assertThat(EpisodeVideos.title(2, " O farol ")).isEqualTo("Ep. 2 · O farol");
        assertThat(EpisodeVideos.title(3, "")).isEqualTo("Ep. 3");
        assertThat(EpisodeVideos.title(1, "x".repeat(100))).hasSize(80);
    }
}
