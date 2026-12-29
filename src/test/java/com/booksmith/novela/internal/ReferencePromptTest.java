package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReferencePromptTest {

    private static final UUID WENDIGO = UUID.randomUUID();

    private static NovelaModel.Scene scene(String narration, String voice) {
        return new NovelaModel.Scene(UUID.randomUUID(), 1, "A criatura vira a cabeça para ele.", narration, List.of(),
                null, null, true, null, null, null, "sheets", voice == null ? null : WENDIGO, voice);
    }

    @Test
    void aCharacterSpeaksTheLineWithTheDescribedVoiceAndEachReferenceIsNamed() {
        var cast = List.of(new ScenePrompts.Cast("Sérgio", "a"), new ScenePrompts.Cast("Wendigo", "b"));
        String prompt = ScenePrompts.referencePrompt(scene("Te achei.", "voz de menina de 8 anos"), null, "realistic",
                cast, java.util.Map.of(WENDIGO, "Wendigo"));
        assertThat(prompt).contains("photorealistic", "@Image1 is the storyboard frame",
                "Sérgio looks exactly like @Image2", "Wendigo looks exactly like @Image3",
                "Wendigo says in Brazilian Portuguese, lips moving in sync, with voz de menina de 8 anos: \"Te achei.\"",
                "No text, no subtitles");
    }

    @Test
    void theAdjustmentEditsTheCurrentVideoAndChangesOnlyWhatWasAsked() {
        String prompt = ScenePrompts.editPrompt("  a capa dela fica vermelha ", List.of(new ScenePrompts.Cast("Lia", "a")));
        assertThat(prompt).startsWith("Edit @Video1. Change only this: a capa dela fica vermelha ")
                .contains("Keep everything else exactly as in @Video1")
                .contains("Lia looks exactly like @Image1")
                .endsWith("No text, no subtitles on screen.");
    }

    @Test
    void withoutASpeakerTheLineIsVoiceOverAndAChangeGoesLast() {
        String prompt = ScenePrompts.referencePrompt(scene("Nada era o mesmo.", null), "câmera parada", "anime",
                List.of(), java.util.Map.of());
        assertThat(prompt).contains("anime style", "Voice-over narration in Brazilian Portuguese, calm narrator voice")
                .endsWith("Important change from the previous attempt: câmera parada");
    }

    @Test
    void theLinesAreSaidInOrderEachWithItsOwnVoice() {
        var lines = List.of(new NovelaModel.Line(null, "Eu não estava sozinho.", "grave, de narrador"),
                new NovelaModel.Line(WENDIGO, "Te achei.", "voz doce de menina de 8 anos"));
        var scene = new NovelaModel.Scene(UUID.randomUUID(), 1, "O wendigo sorri.", "Eu não estava sozinho. Te achei.",
                List.of(WENDIGO), null, null, true, null, null, null, "sheets", null, null, lines);
        String prompt = ScenePrompts.referencePrompt(scene, null, "realistic", List.of(), java.util.Map.of(WENDIGO, "Wendigo"));
        assertThat(prompt).contains("Dialogue, in this exact order, each line by its own distinct voice: ",
                "at 0.5s Voice-over narration in Brazilian Portuguese, with grave, de narrador: \"Eu não estava sozinho.\" "
                        + "Then at 2.5s Wendigo says in Brazilian Portuguese, lips moving in sync, with voz doce de menina "
                        + "de 8 anos: \"Te achei.\"", "Nothing else is spoken");
    }

    @Test
    void theDirectionGivesTheLensTheMoveAndTheLightAndThePromptFollowsTheGuideOrder() {
        var scene = new NovelaModel.Scene(UUID.randomUUID(), 1, "Lia abre a porta do farol.", null, List.of(), null,
                null, true, null, null, null, "sheets", null, null, List.of(), List.of(), "close", "push",
                "noite, luz fria da lua pela janela");
        String prompt = ScenePrompts.referencePrompt(scene, null, "realistic", List.of(), java.util.Map.of(),
                List.of(), 5, false);
        assertThat(prompt).contains("anamorphic", "film grain",
                "CAMERA: close-up on the face, 50mm lens (about 47 degree field of view), shallow depth of field, "
                        + "slow dolly push-in toward the subject",
                "LIGHTING: noite, luz fria da lua pela janela", "Nobody speaks", "No music")
                .doesNotContain("CONTINUITY");
        assertThat(prompt.indexOf("GLOBAL STYLE")).isLessThan(prompt.indexOf("SCENE:"));
        assertThat(prompt.indexOf("CAMERA:")).isLessThan(prompt.indexOf("AUDIO:"));
        assertThat(SceneVideos.frameText(scene)).isEqualTo("Lia abre a porta do farol. Framing: close-up on the face, "
                + "50mm lens (about 47 degree field of view), shallow depth of field. Lighting: noite, luz fria da lua "
                + "pela janela.");
    }

    @Test
    void continuingSaysThePreviousShotIsVideo1AndANewAngle() {
        String prompt = ScenePrompts.referencePrompt(scene("Te achei.", null), null, "anime", List.of(),
                java.util.Map.of(), List.of(), 5, true);
        assertThat(prompt).contains("CONTINUITY: @Video1 is the previous shot", "new camera angle", "Do not repeat @Video1");
    }

    @Test
    void theLinesAreSpreadOverTheShot() {
        assertThat(ScenePrompts.lineStarts(3, 10)).containsExactly(0.5, 3.5, 6.5);
        assertThat(ScenePrompts.lineStarts(1, 5)).containsExactly(0.5);
    }

    @Test
    void emptyLinesGoAwayAndASpeakerOutsideTheSceneBecomesTheNarrator() {
        UUID outro = UUID.randomUUID();
        var clean = SceneLines.cleanLines(List.of(new NovelaModel.Line(WENDIGO, " Te achei. ", " "),
                new NovelaModel.Line(outro, "Corre!", null), new NovelaModel.Line(null, "  ", null)), List.of(WENDIGO));
        assertThat(clean).containsExactly(new NovelaModel.Line(WENDIGO, "Te achei.", null),
                new NovelaModel.Line(null, "Corre!", null));
        assertThat(SceneLines.caption(clean)).isEqualTo("Te achei. Corre!");
    }

    @Test
    void theTextOnlyVideoDescribesEachCharacterFromTheSheetAndHasNoImageReference() {
        var cast = List.of(new ScenePrompts.Described("Lia", "adulta, 30 anos", "cabelo ruivo, olhos verdes"),
                new ScenePrompts.Described("Wendigo", null, ""));
        String prompt = ScenePrompts.textPrompt(scene("Te achei.", "rouca"), "mais devagar", "realistic", cast,
                java.util.Map.of(WENDIGO, "Wendigo"), 5);
        assertThat(prompt).contains("SCENE: A criatura vira a cabeça para ele.",
                        "CHARACTERS: Lia (adulta, 30 anos, cabelo ruivo, olhos verdes). Wendigo. ",
                        "Wendigo says in Brazilian Portuguese", "No text, no subtitles")
                .doesNotContain("@Image", "@Video")
                .endsWith("Important change from the previous attempt: mais devagar");
    }

    @Test
    void theFixedVoiceOfTheCharacterAndOfTheNarratorWinOverTheVoiceWrittenInTheScene() {
        var lines = List.of(new NovelaModel.Line(null, "Era tarde.", "qualquer"),
                new NovelaModel.Line(WENDIGO, "Te achei.", "voz de menina"));
        var scene = new NovelaModel.Scene(UUID.randomUUID(), 1, "O wendigo sorri.", "Era tarde. Te achei.",
                List.of(WENDIGO), null, null, true, null, null, null, "sheets", null, null, lines);
        var voices = new ScenePrompts.Voices(java.util.Map.of(WENDIGO, "grave e rouca, de criatura antiga"),
                "feminina, calma, de contadora de histórias");
        String prompt = ScenePrompts.referencePrompt(scene, null, "realistic", List.of(),
                java.util.Map.of(WENDIGO, "Wendigo"), List.of(), 5, false, voices, 0);
        assertThat(prompt).contains("Voice-over narration in Brazilian Portuguese, with feminina, calma, de contadora "
                        + "de histórias (the same voice in every scene): \"Era tarde.\"",
                "Wendigo says in Brazilian Portuguese, lips moving in sync, with grave e rouca, de criatura antiga (the "
                        + "same voice in every scene): \"Te achei.\"")
                .doesNotContain("voz de menina", "qualquer");
    }

    @Test
    void withoutAFixedVoiceTheSceneVoiceStays() {
        var voices = new ScenePrompts.Voices(java.util.Map.of(), null);
        String prompt = ScenePrompts.referencePrompt(scene("Te achei.", "voz de menina de 8 anos"), null, "realistic",
                List.of(), java.util.Map.of(WENDIGO, "Wendigo"), List.of(), 5, false, voices, 0);
        assertThat(prompt).contains("with voz de menina de 8 anos: \"Te achei.\"").doesNotContain("same voice");
    }

    @Test
    void theLastFrameOfThePreviousShotHoldsContinuityWithANewAngle() {
        var cast = List.of(new ScenePrompts.Cast("Ana", "a"));
        String prompt = ScenePrompts.referencePrompt(scene(null, null), null, "realistic", cast, java.util.Map.of(),
                List.of(), 5, false, ScenePrompts.Voices.NONE, 3);
        assertThat(prompt).contains("CONTINUITY: @Image3 is the last moment of the previous shot",
                "this is a new camera angle after the cut, so do not copy its framing");
        String without = ScenePrompts.referencePrompt(scene(null, null), null, "realistic", cast, java.util.Map.of(),
                List.of(), 5, false, ScenePrompts.Voices.NONE, 0);
        assertThat(without).doesNotContain("CONTINUITY");
    }
}
