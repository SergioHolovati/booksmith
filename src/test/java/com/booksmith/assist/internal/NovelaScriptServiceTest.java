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
    void eachChapterGetsItsShareOfTheBudgetInOrder() {
        var one = new ChapterText(UUID.randomUUID(), 1, "Um", List.of(new Block("a", "x".repeat(5_000))));
        var two = new ChapterText(UUID.randomUUID(), 2, "Dois", List.of(new Block("b", "fim do livro")));
        String text = NovelaScriptService.bookText(List.of(one, two), 4_000);
        assertThat(text).startsWith("## Um").contains("## Dois", "fim do livro");
        assertThat(text.indexOf("## Dois")).isLessThan(2_200);
    }

    @Test
    void theRequestListsTheCastWithAgesAndKeepsTheBookInsideTheMarks() {
        String request = NovelaScriptService.request("O Farol", "anime", CAST, 3, "texto");
        assertThat(request).contains("- Ben (Criança)", "Episódios: 3", "<material>\ntexto\n</material>");
    }
}
