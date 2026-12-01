package com.booksmith.assist.internal;

import com.booksmith.assist.api.NovelaScripts;
import com.booksmith.manuscript.api.Manuscripts.Block;
import com.booksmith.manuscript.api.Manuscripts.ChapterText;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NovelaScriptServiceTest {

    private static final UUID LIA = UUID.randomUUID();
    private static final UUID BEN = UUID.randomUUID();
    private static final List<NovelaScripts.CastMember> CAST = List.of(
            new NovelaScripts.CastMember(LIA, "Lia Moraes", "Adulto"), new NovelaScripts.CastMember(BEN, "Ben", "Criança"));

    @Test
    void onlyCastNamesBecomeCharactersAndExtraEpisodesAndScenesAreDropped() {
        var scenes = new java.util.ArrayList<IdeaModel.ScriptScene>();
        scenes.add(new IdeaModel.ScriptScene("Lia abre a padaria ao amanhecer, plano médio.", "— Mais um dia.",
                List.of("lia moraes", "Dona Celeste")));
        scenes.add(new IdeaModel.ScriptScene(" ", "vazia", List.of()));
        for (int i = 0; i < 8; i++) {
            scenes.add(new IdeaModel.ScriptScene("Ben corre na praça " + i, "", List.of("Ben", "BEN")));
        }
        var written = List.of(new IdeaModel.ScriptEpisode("O começo", "Lia e Ben.", scenes),
                new IdeaModel.ScriptEpisode("A mais", "Sobra.", scenes));

        List<NovelaScripts.Episode> episodes = NovelaScriptService.clean(written, CAST, 1);

        assertThat(episodes).hasSize(1);
        var first = episodes.getFirst();
        assertThat(first.scenes()).hasSize(NovelaScripts.SCENES_PER_EPISODE);
        assertThat(first.scenes().getFirst().characterIds()).containsExactly(LIA);
        assertThat(first.scenes().get(1).characterIds()).containsExactly(BEN);
    }

    @Test
    void theSpeakerMustBeInTheSceneOtherwiseItIsTheNarrator() {
        var scenes = List.of(
                new IdeaModel.ScriptScene("Ben grita.", "Te achei.", List.of("Ben"), "ben", "voz de menina de 8 anos"),
                new IdeaModel.ScriptScene("Lia corre.", "Fuja!", List.of("Lia Moraes"), "Ben", ""));
        var episodes = NovelaScriptService.clean(List.of(new IdeaModel.ScriptEpisode("T", "S", scenes)), CAST, 1);
        var first = episodes.getFirst().scenes().getFirst();
        assertThat(first.speakerId()).isEqualTo(BEN);
        assertThat(first.voice()).isEqualTo("voz de menina de 8 anos");
        assertThat(episodes.getFirst().scenes().get(1).speakerId()).isNull();
    }

    @Test
    void eachChapterGetsItsShareOfTheBudgetInOrder() {
        var one = new ChapterText(UUID.randomUUID(), 1, "Um", List.of(new Block("a", "x".repeat(5_000))));
        var two = new ChapterText(UUID.randomUUID(), 2, "Dois", List.of(new Block("b", "fim do livro")));
        String text = NovelaScriptService.bookText(List.of(one, two), 4_000);
        assertThat(text).startsWith("## Um").contains("## Dois", "fim do livro");
        assertThat(text.indexOf("## Dois")).isLessThan(2_200);
    }

    @Test
    void theRequestListsTheCastWithAgesAndKeepsTheBookInsideTheMarks() {
        String request = NovelaScriptService.request("O Farol", null, "anime", CAST, 3, "texto");
        assertThat(request).contains("- Ben (Criança)", "Episódios: 3", "<material>\ntexto\n</material>")
                .doesNotContain("Material: só");
    }

    @Test
    void momentsKeepOnlyKnownChaptersAndCastNames() {
        var one = new ChapterText(UUID.randomUUID(), 1, "O farol", List.of(new Block("a", "texto")));
        var two = new ChapterText(UUID.randomUUID(), 2, "A tempestade", List.of(new Block("b", "texto")));
        var found = new java.util.ArrayList<IdeaModel.FoundMoment>();
        found.add(new IdeaModel.FoundMoment(2, "O barco sem luz", "Lia vê o barco.", "Lá de cima, viu um barco.",
                List.of("Lia Moraes", "Dona Celeste")));
        found.add(new IdeaModel.FoundMoment(9, "Capítulo que não existe", "x", "", List.of()));
        found.add(new IdeaModel.FoundMoment(1, " ", "sem título", "", List.of()));

        List<NovelaScripts.Moment> moments = NovelaScriptService.cleanMoments(found, CAST, List.of(one, two));

        assertThat(moments).hasSize(1);
        assertThat(moments.getFirst().chapterId()).isEqualTo(two.chapterId());
        assertThat(moments.getFirst().chapterTitle()).isEqualTo("A tempestade");
        assertThat(moments.getFirst().characterIds()).containsExactly(LIA);
    }

    @Test
    void withASingleChapterEveryMomentBelongsToIt() {
        var only = new ChapterText(UUID.randomUUID(), 7, "Sete", List.of(new Block("a", "texto")));
        var found = List.of(new IdeaModel.FoundMoment(0, "A chegada", "Ben chega.", "", List.of("Ben")));
        assertThat(NovelaScriptService.cleanMoments(found, CAST, List.of(only)).getFirst().chapterPosition())
                .isEqualTo(7);
    }

    @Test
    void theChosenMomentsAreNumberedForTheEpisodes() {
        var moment = new NovelaScripts.Moment(UUID.randomUUID(), 3, "Três", "A fuga", "Ben foge.", "— Corre!",
                List.of(BEN));
        assertThat(NovelaScriptService.momentsMaterial(List.of(moment)))
                .contains("## Momento 1 (Capítulo 3): A fuga", "Ben foge.", "Trecho: — Corre!");
    }

    @Test
    void aChapterRequestSaysTheMaterialIsOnlyThatChapter() {
        String request = NovelaScriptService.request("O Farol", "A tempestade", "anime", CAST, 2, "texto");
        assertThat(request).contains("Material: só o capítulo \"A tempestade\"");
    }
}
