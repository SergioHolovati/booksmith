package com.booksmith.assist.internal;

import com.booksmith.assist.internal.IdeaModel.FoundEvent;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.universe.api.Universes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class TimelineSuggestionServiceTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID BOOK = UUID.randomUUID();
    private static final UUID UNIVERSE = UUID.randomUUID();
    private final UUID lia = UUID.randomUUID();
    private final UUID tomas = UUID.randomUUID();
    private final UUID farol = UUID.randomUUID();
    private final UUID ch1 = UUID.randomUUID();
    private final UUID ch2 = UUID.randomUUID();

    private final AiUsage usage = mock(AiUsage.class);
    private final IdeaModel model = mock(IdeaModel.class);
    private final Manuscripts manuscripts = mock(Manuscripts.class);
    private final Universes universes = mock(Universes.class);
    private TimelineSuggestionService service;

    @BeforeEach
    void setUp() {
        when(usage.model()).thenReturn(model);
        when(usage.remaining(OWNER)).thenReturn(2);
        when(usage.run(eq(OWNER), anyString(), anyString(), anyString(), any(Supplier.class), any()))
                .thenAnswer(i -> ((Supplier<Object>) i.getArgument(4)).get());
        when(manuscripts.bookText(OWNER, BOOK)).thenReturn(new Manuscripts.BookText(BOOK, "O Farol", UNIVERSE, List.of(
                new Manuscripts.ChapterText(ch1, 1, "A carta", List.of(
                        new Manuscripts.Block("b1", "Lia achou a carta no farol."),
                        new Manuscripts.Block("b2", "Ela leu tudo de uma vez."),
                        new Manuscripts.Block("b3", "Tomás dormia no barco."))),
                new Manuscripts.ChapterText(ch2, 2, "A partida", List.of(
                        new Manuscripts.Block("b4", "Tomás partiu ao amanhecer."))))));
        when(universes.entities(UNIVERSE)).thenReturn(List.of(
                new Universes.KnownEntity(lia, "character", "Lia Moreira", List.of("Li"), Map.of()),
                new Universes.KnownEntity(tomas, "character", "Tomás", List.of(), Map.of()),
                new Universes.KnownEntity(farol, "place", "Farol de Vel", List.of("o farol"), Map.of())));
        when(universes.brief(UNIVERSE)).thenReturn(new Universes.Brief("Vel", List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of("Ano 312 — A grande enchente")));
        service = new TimelineSuggestionService(usage, manuscripts, universes);
    }

    @Test
    void wholeBookResolvesChaptersCharactersAndPlacesAndDropsWhatIsNotKnown() {
        when(model.timeline(any())).thenReturn(List.of(
                new FoundEvent(1, "Lia encontra a carta", "", "Lia acha a carta no farol.", List.of("Lia Moreira", "Zé"), "o farol"),
                new FoundEvent(2, "Tomás parte", "ao amanhecer", "Ele vai embora de barco.", List.of("tomas"), "Lua"),
                new FoundEvent(9, "Lia encontra a carta", "", "repetido", List.of(), "")));

        var result = service.suggest(OWNER, BOOK, null);

        assertThat(result.analyzedChapters()).isEqualTo(2);
        assertThat(result.suggestions()).hasSize(2);
        var first = result.suggestions().getFirst();
        assertThat(first.chapterId()).isEqualTo(ch1);
        assertThat(first.characterIds()).containsExactly(lia); // "Zé" não tem ficha
        assertThat(first.placeId()).isEqualTo(farol);
        var second = result.suggestions().get(1);
        assertThat(second.characterIds()).containsExactly(tomas); // sem acento também casa
        assertThat(second.placeId()).isNull();
        assertThat(second.whenLabel()).isEqualTo("ao amanhecer");
        // O que já está na linha do tempo vai no pedido, para não repetir
        ArgumentCaptor<IdeaModel.Prompt> prompt = ArgumentCaptor.forClass(IdeaModel.Prompt.class);
        verify(model).timeline(prompt.capture());
        assertThat(prompt.getValue().user()).contains("Ano 312 — A grande enchente").contains("## Capítulo 2: A partida");
    }

    @Test
    void oneCharacterSendsOnlyTheParagraphsThatCiteThemAndTheyAreAlwaysInTheEvent() {
        when(model.timeline(any())).thenReturn(List.of(new FoundEvent(1, "Lia lê a carta", "", "", List.of(), "")));

        var result = service.suggest(OWNER, BOOK, lia);

        ArgumentCaptor<IdeaModel.Prompt> prompt = ArgumentCaptor.forClass(IdeaModel.Prompt.class);
        verify(model).timeline(prompt.capture());
        assertThat(prompt.getValue().user()).contains("Lia achou a carta").contains("Ela leu tudo")
                .doesNotContain("Tomás dormia").doesNotContain("Capítulo 2");
        assertThat(prompt.getValue().system()).contains("Foco: só os acontecimentos de que Lia Moreira participa");
        assertThat(result.analyzedChapters()).isEqualTo(1);
        assertThat(result.suggestions().getFirst().characterIds()).containsExactly(lia);
    }

    @Test
    void characterWhoNeverAppearsDoesNotCallTheAi() {
        UUID nobody = UUID.randomUUID();
        when(universes.entities(UNIVERSE)).thenReturn(List.of(
                new Universes.KnownEntity(nobody, "character", "Bento", List.of(), Map.of())));
        when(usage.enabled()).thenReturn(true);

        var result = service.suggest(OWNER, BOOK, nobody);

        assertThat(result.analyzedChapters()).isZero();
        assertThat(result.suggestions()).isEmpty();
        verify(model, never()).timeline(any());
    }

    @Test
    void characterFromAnotherUniverseIsNotFound() {
        assertThatThrownBy(() -> service.suggest(OWNER, BOOK, UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("character_not_found"));
    }

    @Test
    void longBookGoesInPartsAndSaysWhenItWasCut() {
        String big = "x".repeat(TimelineSuggestionService.PART_CHARS - 100);
        List<Manuscripts.ChapterText> chapters = new java.util.ArrayList<>();
        for (int i = 1; i <= TimelineSuggestionService.MAX_PARTS + 1; i++) {
            chapters.add(new Manuscripts.ChapterText(UUID.randomUUID(), i, "C" + i, List.of(new Manuscripts.Block("b", big))));
        }
        when(manuscripts.bookText(OWNER, BOOK)).thenReturn(new Manuscripts.BookText(BOOK, "Longo", UNIVERSE, chapters));
        when(model.timeline(any())).thenReturn(List.of());

        var result = service.suggest(OWNER, BOOK, null);

        assertThat(result.partial()).isTrue();
        verify(model, org.mockito.Mockito.times(TimelineSuggestionService.MAX_PARTS)).timeline(any());
    }
}
