package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReferencePromptTest {

    private static final UUID WENDIGO = UUID.randomUUID();

    private static NovelaStudio.Scene scene(String narration, String voice) {
        return new NovelaStudio.Scene(UUID.randomUUID(), 1, "A criatura vira a cabeça para ele.", narration, List.of(),
                null, null, true, null, null, null, "sheets", voice == null ? null : WENDIGO, voice);
    }

    @Test
    void aCharacterSpeaksTheLineWithTheDescribedVoiceAndEachReferenceIsNamed() {
        var cast = List.of(new NovelaStudio.Cast("Sérgio", "a"), new NovelaStudio.Cast("Wendigo", "b"));
        String prompt = NovelaStudio.referencePrompt(scene("Te achei.", "voz de menina de 8 anos"), null, "realistic",
                cast, java.util.Map.of(WENDIGO, "Wendigo"));
        assertThat(prompt).contains("photorealistic", "@Image1 is the storyboard frame",
                "Sérgio looks exactly like @Image2", "Wendigo looks exactly like @Image3",
                "Wendigo says in Brazilian Portuguese, lips moving in sync, with voz de menina de 8 anos: \"Te achei.\"",
                "No text, no subtitles");
    }

    @Test
    void withoutASpeakerTheLineIsVoiceOverAndAChangeGoesLast() {
        String prompt = NovelaStudio.referencePrompt(scene("Nada era o mesmo.", null), "câmera parada", "anime",
                List.of(), java.util.Map.of());
        assertThat(prompt).contains("anime style", "Voice-over narration in Brazilian Portuguese, calm narrator voice")
                .endsWith("Important change from the previous attempt: câmera parada");
    }

    @Test
    void theLinesAreSaidInOrderEachWithItsOwnVoice() {
        var lines = List.of(new NovelaStudio.Line(null, "Eu não estava sozinho.", "grave, de narrador"),
                new NovelaStudio.Line(WENDIGO, "Te achei.", "voz doce de menina de 8 anos"));
        var scene = new NovelaStudio.Scene(UUID.randomUUID(), 1, "O wendigo sorri.", "Eu não estava sozinho. Te achei.",
                List.of(WENDIGO), null, null, true, null, null, null, "sheets", null, null, lines);
        String prompt = NovelaStudio.referencePrompt(scene, null, "realistic", List.of(), java.util.Map.of(WENDIGO, "Wendigo"));
        assertThat(prompt).contains("Dialogue, in this exact order, each line by its own distinct voice: ",
                "Voice-over narration in Brazilian Portuguese, with grave, de narrador: \"Eu não estava sozinho.\" "
                        + "Then Wendigo says in Brazilian Portuguese, lips moving in sync, with voz doce de menina de 8 anos: "
                        + "\"Te achei.\"");
    }

    @Test
    void emptyLinesGoAwayAndASpeakerOutsideTheSceneBecomesTheNarrator() {
        UUID outro = UUID.randomUUID();
        var clean = NovelaStudio.cleanLines(List.of(new NovelaStudio.Line(WENDIGO, " Te achei. ", " "),
                new NovelaStudio.Line(outro, "Corre!", null), new NovelaStudio.Line(null, "  ", null)), List.of(WENDIGO));
        assertThat(clean).containsExactly(new NovelaStudio.Line(WENDIGO, "Te achei.", null),
                new NovelaStudio.Line(null, "Corre!", null));
        assertThat(NovelaStudio.caption(clean)).isEqualTo("Te achei. Corre!");
    }
}
