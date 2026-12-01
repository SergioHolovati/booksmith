package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReferencePromptTest {

    private static NovelaStudio.Scene scene(String narration, String voice) {
        return new NovelaStudio.Scene(UUID.randomUUID(), 1, "A criatura vira a cabeça para ele.", narration, List.of(),
                null, null, true, null, null, null, "sheets", null, voice);
    }

    @Test
    void aCharacterSpeaksTheLineWithTheDescribedVoiceAndEachReferenceIsNamed() {
        var cast = List.of(new NovelaStudio.Cast("Sérgio", "a"), new NovelaStudio.Cast("Wendigo", "b"));
        String prompt = NovelaStudio.referencePrompt(scene("Te achei.", "voz de menina de 8 anos"), null, "realistic",
                cast, "Wendigo");
        assertThat(prompt).contains("photorealistic", "@Image1 is the storyboard frame",
                "Sérgio looks exactly like @Image2", "Wendigo looks exactly like @Image3",
                "Wendigo says in Brazilian Portuguese, lips moving in sync, with voz de menina de 8 anos: \"Te achei.\"",
                "No text, no subtitles");
    }

    @Test
    void withoutASpeakerTheLineIsVoiceOverAndAChangeGoesLast() {
        String prompt = NovelaStudio.referencePrompt(scene("Nada era o mesmo.", null), "câmera parada", "anime",
                List.of(), null);
        assertThat(prompt).contains("anime style", "Voice-over narration in Brazilian Portuguese, calm narrator voice")
                .endsWith("Important change from the previous attempt: câmera parada");
    }
}
