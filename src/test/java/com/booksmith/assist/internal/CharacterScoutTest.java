package com.booksmith.assist.internal;

import com.booksmith.assist.internal.IdeaModel.FoundCharacter;
import com.booksmith.assist.internal.IdeaModel.Trait;
import com.booksmith.manuscript.api.Manuscripts.Block;
import com.booksmith.manuscript.api.Manuscripts.ChapterText;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CharacterScoutTest {

    private static ChapterText chapter(String... paragraphs) {
        List<Block> blocks = java.util.Arrays.stream(paragraphs).map(p -> new Block(UUID.randomUUID().toString(), p)).toList();
        return new ChapterText(UUID.randomUUID(), 1, "Capítulo", blocks);
    }

    private final List<ChapterText> book = List.of(
            chapter("Quando o sol nasceu, Lia Moraes abriu a padaria. Ela chamou o Caio Brandão para ajudar.",
                    "— Bom dia — disse Dona Celeste, com o cabelo grisalho preso.",
                    "Caio Brandão riu. Depois, Caio foi ao porto com Lia.",
                    "Em Janeiro, Dona Celeste voltou a Vila Serena."),
            chapter("Mais tarde, Dona Celeste contou tudo para Caio. A Vila Serena dormia."));

    @Test
    void findsRepeatedNamesMidSentenceAndSkipsWhoHasASheet() {
        var found = CharacterScout.candidates(book, List.of("Lia Moraes"));
        var names = found.stream().map(CharacterScout.Candidate::name).toList();

        assertThat(names).contains("Celeste", "Caio Brandão", "Caio", "Vila Serena");
        assertThat(names).doesNotContain("Lia", "Lia Moraes", "Janeiro", "Em Janeiro", "Quando", "Dona", "Bom", "Ela",
                "Depois");
        var celeste = found.stream().filter(c -> c.name().equals("Celeste")).findFirst().orElseThrow();
        assertThat(celeste.mentions()).isEqualTo(3);
        assertThat(celeste.excerpts()).hasSizeLessThanOrEqualTo(CharacterScout.MAX_EXCERPTS)
                .anyMatch(e -> e.contains("cabelo grisalho"));
    }

    @Test
    void aNameThatAppearsOnceIsNotACandidate() {
        var found = CharacterScout.candidates(List.of(chapter("Ontem encontrei o Rafael na feira.")), List.of());
        assertThat(found).isEmpty();
    }

    @Test
    void onlyNamesTheFilterFoundSurviveAndAppearanceUsesKnownFields() {
        var candidates = CharacterScout.candidates(book, List.of("Lia Moraes"));
        var answer = List.of(
                new FoundCharacter("Caio Brandão", List.of("Caio"), "supporting", "", "padeiro",
                        "Amigo da Lia.", List.of(new Trait("hairColor", "Preto"), new Trait("wingSpan", "2 m"))),
                new FoundCharacter("Celeste", List.of(), "boss", "", "", "Vizinha.", List.of()),
                new FoundCharacter("Rafael Inventado", List.of(), "minor", "", "", "Não existe.", List.of()),
                new FoundCharacter("Lia Moraes", List.of(), "protagonist", "", "", "Já tem ficha.", List.of()));

        var suggestions = CharacterSuggestionService.clean(answer, candidates, List.of("Lia Moraes"));

        assertThat(suggestions).extracting(CharacterSuggestionService.Suggestion::name)
                .containsExactly("Caio Brandão", "Celeste");
        var caio = suggestions.getFirst();
        assertThat(caio.mentions()).isEqualTo(4);
        assertThat(caio.appearance()).containsExactly(new Trait("hairColor", "Preto"));
        assertThat(suggestions.get(1).role()).isEqualTo("minor");
    }

    @Test
    void theRequestCarriesOnlyTheExcerptsInsideTheMaterialMarks() {
        var candidates = CharacterScout.candidates(book, List.of());
        String request = CharacterSuggestionService.request("O Farol", candidates, List.of());
        assertThat(request).contains("<material>", "</material>", "## Celeste", "apparentAge:");
        assertThat(request.indexOf("## Celeste")).isGreaterThan(request.indexOf("<material>"));
    }
}
