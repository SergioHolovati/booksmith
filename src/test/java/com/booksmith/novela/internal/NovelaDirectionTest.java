package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Direção e acabamento da novela (29/12/2026): vozes fixas e o acabamento do filme pelo estilo. */
class NovelaDirectionTest {

    @Test
    void theFilmedStyleGetsTheCinemaFinishAnimationTheSoftOneAndOffMeansNone() {
        assertThat(NovelaFilms.finishFor("realistic", true)).isEqualTo(VideoStorage.Finish.CINEMA);
        assertThat(NovelaFilms.finishFor("anime", true)).isEqualTo(VideoStorage.Finish.SOFT);
        assertThat(NovelaFilms.finishFor("render3d", true)).isEqualTo(VideoStorage.Finish.SOFT);
        assertThat(NovelaFilms.finishFor("realistic", false)).isEqualTo(VideoStorage.Finish.NONE);
    }

    @Test
    void theTypedVoiceIsTrimmedEmptyMeansNoneAndTooLongIsRefused() {
        assertThat(NovelaService.voiceText("  grave,   calma ")).isEqualTo("grave, calma");
        assertThat(NovelaService.voiceText("   ")).isNull();
        assertThat(NovelaService.voiceText(null)).isNull();
        assertThatThrownBy(() -> NovelaService.voiceText("a".repeat(81)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("novela_voice_invalid"));
    }

    @Test
    void theNovelaVoicesTakeOnlyTheCastWithAVoiceAndTheNarrator() {
        UUID ana = UUID.randomUUID();
        UUID bia = UUID.randomUUID();
        var cast = List.of(
                new NovelaService.CastMember(ana, "Ana", List.of(), null, null, true, null, null, List.of(), "aguda"),
                new NovelaService.CastMember(bia, "Bia", List.of(), null, null, true, null, null, List.of(), " "));
        var novela = new NovelaService.Novela(UUID.randomUUID(), "Livro", "realistic", cast, false, "calma", true);
        ScenePrompts.Voices voices = SceneVideos.voices(novela);
        assertThat(voices.of(ana)).isEqualTo("aguda");
        assertThat(voices.of(bia)).isNull();
        assertThat(voices.of(null)).isEqualTo("calma");
    }
}
