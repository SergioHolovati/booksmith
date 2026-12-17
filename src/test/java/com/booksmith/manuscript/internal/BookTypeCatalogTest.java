package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.api.BookTypes;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** O catálogo de tipos: um arquivo por gênero, revisões próprias com tarefa, e o que cada tipo esconde. */
class BookTypeCatalogTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final BookTypeCatalog catalog = new BookTypeCatalog(mapper);

    @Test
    void everyGenreHasItsTypeInOrderWithSpellingFirst() {
        assertThat(catalog.all()).extracting(BookTypes.BookType::id)
                .containsExactlyInAnyOrder(java.util.Arrays.stream(BookGenre.values()).map(Enum::name).toArray(String[]::new));
        assertThat(catalog.all().getFirst().id()).isEqualTo("FICTION");
        assertThat(catalog.all().getLast().id()).isEqualTo("OTHER");
        catalog.all().forEach(t -> assertThat(t.reviews().getFirst().id()).as(t.id()).isEqualTo("spelling"));
    }

    @Test
    void aPoemIsNotCheckedForPlotHolesAndABiographyChecksDatesAndSources() {
        assertThat(ids(catalog.of("POETRY"))).doesNotContain("holes", "continuity", "improvements")
                .contains("imagery", "sound", "form");
        assertThat(ids(catalog.of("BIOGRAPHY"))).contains("chronology", "sources", "real_people")
                .doesNotContain("holes");
        assertThat(ids(catalog.of("FICTION"))).containsExactly("spelling", "style", "holes", "continuity", "improvements");
        assertThat(catalog.of("BIOGRAPHY").names().get("characters")).containsEntry("pt", "Pessoas");
        assertThat(catalog.of("POETRY").tools().cast()).isFalse();
        assertThat(catalog.of("POETRY").note()).contains("licença poética");
    }

    @Test
    void builtInReviewsGetTheirLabelsAndScopeFromCode() {
        BookTypes.Review holes = catalog.of("FICTION").review("holes").orElseThrow();
        assertThat(holes.builtIn()).isTrue();
        assertThat(holes.label()).containsEntry("pt", "Furos de roteiro");
        assertThat(holes.book()).isTrue();
        BookTypes.Review chronology = catalog.of("BIOGRAPHY").review("chronology").orElseThrow();
        assertThat(chronology.task()).startsWith("Tarefa: cronologia");
        assertThat(chronology.book()).isTrue();
    }

    @Test
    void anUnknownGenreFallsBackToOther() {
        assertThat(catalog.of("NADA").id()).isEqualTo("OTHER");
        assertThat(catalog.of(null).id()).isEqualTo("OTHER");
    }

    @Test
    void springBuildsTheCatalogWithTheJsonMapper() {
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.registerBean(JsonMapper.class, () -> JsonMapper.builder().build());
            context.register(BookTypeCatalog.class);
            context.refresh();
            assertThat(context.getBean(BookTypeCatalog.class).all()).hasSize(19);
        }
    }

    @Test
    void aMissingTypeOrABadReviewStopsTheApi() {
        List<BookTypes.BookType> some = new ArrayList<>(catalog.all());
        some.removeIf(t -> t.id().equals("DIARY"));
        assertThatThrownBy(() -> BookTypeCatalog.validate(some)).hasMessageContaining("DIARY");

        BookTypes.BookType diary = catalog.of("DIARY");
        List<BookTypes.BookType> bad = new ArrayList<>(some);
        bad.add(new BookTypes.BookType(diary.id(), diary.family(), diary.order(), diary.label(), diary.description(),
                diary.unit(), true, false, false, diary.tools(), Map.of(), List.of(), "",
                List.of(new BookTypes.Review("spelling", Map.of(), Map.of(), null, false, 0),
                        new BookTypes.Review("mystery", Map.of("pt", "X", "en", "X"), Map.of(), "Confira tudo", false, 5)),
                List.of(), List.of()));
        assertThatThrownBy(() -> BookTypeCatalog.validate(bad)).hasMessageContaining("mystery");
    }

    @Test
    void onlyVerseBooksHavePoemFormsAndTheSonnetIsFourFourThreeThree() {
        var sonnet = catalog.of("POETRY").form("soneto").orElseThrow();
        assertThat(sonnet.stanzas()).containsExactly(4, 4, 3, 3);
        assertThat(sonnet.meter()).containsExactly(10);
        assertThat(catalog.of("CORDEL").form("sextilha").orElseThrow().rhyme()).containsExactly("xAxAxA");
        assertThat(catalog.of("CORDEL").form("soneto")).isEmpty();
        assertThat(catalog.of("POETRY").form(null)).isEmpty();
        catalog.all().stream().filter(t -> !t.verse()).forEach(t -> assertThat(t.forms()).as(t.id()).isEmpty());
    }

    @Test
    void aNewChapterTakesTheUnitOfTheTypeOrTodaysDateInADiary() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneOffset.UTC);
        ChapterService service = new ChapterService(mock(BookService.class), mock(ChapterRepository.class),
                mock(ChapterVersionRepository.class), mock(ChapterHistory.class), mock(WritingStatsService.class),
                mapper, mock(org.springframework.context.ApplicationEventPublisher.class), clock,
                mock(jakarta.persistence.EntityManager.class), catalog);

        assertThat(service.defaultTitle(book(BookGenre.POETRY, BookLanguage.DEFAULT), 3)).isEqualTo("Poema 3");
        assertThat(service.defaultTitle(book(BookGenre.RECIPES, BookLanguage.DEFAULT), 2)).isEqualTo("Receita 2");
        // 02:00 UTC do dia 17 ainda é dia 16 no Brasil
        assertThat(service.defaultTitle(book(BookGenre.DIARY, BookLanguage.DEFAULT), 9)).isEqualTo("16/12/2026");
    }

    private static Book book(BookGenre genre, BookLanguage language) {
        return Book.builder().id(UUID.randomUUID()).title("Livro").genre(genre).language(language).build();
    }

    private static List<String> ids(BookTypes.BookType type) {
        return type.reviews().stream().map(BookTypes.Review::id).toList();
    }
}
