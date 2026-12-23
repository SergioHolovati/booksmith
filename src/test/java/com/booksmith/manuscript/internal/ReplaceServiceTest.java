package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReplaceServiceTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final BookService bookService = mock(BookService.class);
    private final ChapterRepository chapterRepository = mock(ChapterRepository.class);
    private final ChapterService chapterService = mock(ChapterService.class);
    private final ChapterNoteRepository chapterNotes = mock(ChapterNoteRepository.class);
    private final BookNoteService bookNotes = mock(BookNoteService.class);
    private final com.booksmith.universe.api.Universes universes = mock(com.booksmith.universe.api.Universes.class);
    private final ReplaceService service = new ReplaceService(bookService, chapterRepository, chapterService, mapper,
            chapterNotes, bookNotes, universes);
    private final UUID owner = UUID.randomUUID();
    private final UUID bookId = UUID.randomUUID();

    private Chapter chapter(String title, int position, String json, String plain) {
        return Chapter.builder().id(UUID.randomUUID()).bookId(bookId).position(position).title(title).version(2)
                .content(json).contentText(plain).build();
    }

    private static String doc(String... paragraphs) {
        StringBuilder out = new StringBuilder("{\"type\":\"doc\",\"content\":[");
        for (int i = 0; i < paragraphs.length; i++) {
            out.append(i > 0 ? "," : "").append("{\"type\":\"paragraph\",\"attrs\":{\"id\":\"b_").append(i)
                    .append("\"},\"content\":[").append(paragraphs[i]).append("]}");
        }
        return out.append("]}").toString();
    }

    private static String text(String value) {
        return "{\"type\":\"text\",\"text\":\"" + value + "\"}";
    }

    private static String mention(String label) {
        return "{\"type\":\"mention\",\"attrs\":{\"id\":\"" + UUID.randomUUID() + "\",\"kind\":\"character\",\"label\":\"" + label + "\"}}";
    }

    @Test
    void findsByChapterWithSnippetsAndCountsMentionsApart() {
        Chapter one = chapter("Capítulo 1", 1, doc(text("Lia subiu. Lia desceu."), mention("Lia") + "," + text(" e Liana riu.")),
                "Lia subiu. Lia desceu. Lia e Liana riu.");
        Chapter two = chapter("Capítulo 2", 2, doc(text("Ninguém aqui.")), "Ninguém aqui.");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one, two));

        var hits = service.search(owner, bookId, new ReplaceService.Query("lia", false, true), null);

        assertThat(hits).hasSize(1);
        assertThat(hits.getFirst().count()).isEqualTo(2);
        assertThat(hits.getFirst().mentions()).isEqualTo(1);
        assertThat(hits.getFirst().snippets()).hasSize(3).first().asString().startsWith("Lia subiu");
        // Sem "palavra inteira", Liana também conta
        assertThat(service.search(owner, bookId, new ReplaceService.Query("lia", false, false), null).getFirst().count())
                .isEqualTo(3);
    }

    @Test
    void replacesFollowingTheCaseAndSavesWithAVersionToUndo() {
        Chapter one = chapter("Capítulo 1", 1, doc(text("Lia gritou: LIA! e lia baixinho."), mention("Lia")), "");
        Chapter two = chapter("Capítulo 2", 2, doc(text("Sem nada.")), "");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one, two));
        when(chapterService.applyReplacement(eq(owner), eq(one), any(JsonNode.class), anyString())).thenReturn(one);

        var done = service.replace(owner, bookId, new ReplaceService.Query("lia", false, true), "ana", null);

        assertThat(done).extracting(ReplaceService.Replaced::count).containsExactly(3);
        ArgumentCaptor<JsonNode> saved = ArgumentCaptor.forClass(JsonNode.class);
        verify(chapterService).applyReplacement(eq(owner), eq(one), saved.capture(), eq("Antes de trocar \"lia\" por \"ana\""));
        JsonNode paragraphs = saved.getValue().get("content");
        assertThat(paragraphs.get(0).get("content").get(0).get("text").asString()).isEqualTo("Ana gritou: ANA! e ana baixinho.");
        // A menção não muda: o nome dela vem da ficha
        assertThat(paragraphs.get(1).get("content").get(0).get("attrs").get("label").asString()).isEqualTo("Lia");
        verify(chapterService, never()).applyReplacement(eq(owner), eq(two), any(), anyString());
    }

    @Test
    void onlyTheChosenChaptersAndMatchCaseIsExact() {
        Chapter one = chapter("Capítulo 1", 1, doc(text("Lia e lia.")), "");
        Chapter two = chapter("Capítulo 2", 2, doc(text("Lia.")), "");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one, two));
        when(chapterService.applyReplacement(any(), any(), any(), anyString())).thenAnswer(i -> i.getArgument(1));

        var done = service.replace(owner, bookId, new ReplaceService.Query("Lia", true, true), "Ana", List.of(two.getId()));

        assertThat(done).extracting(ReplaceService.Replaced::chapterId).containsExactly(two.getId());
        assertThat(ReplaceService.replaceAll(ReplaceService.pattern(new ReplaceService.Query("Lia", true, false)),
                "Lia e lia.", "Ana", true)).isEqualTo("Ana e lia.");
    }

    @Test
    void emptyOrTooLongSearchIsRefusedAndTheBookMustBeTheirs() {
        assertThatThrownBy(() -> ReplaceService.pattern(new ReplaceService.Query("  ", false, false)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("search_empty"));
        assertThatThrownBy(() -> ReplaceService.pattern(new ReplaceService.Query("x".repeat(101), false, false)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("search_too_long"));
        when(bookService.require(owner, bookId)).thenThrow(ApiException.notFound("book_not_found", "x"));
        assertThatThrownBy(() -> service.search(owner, bookId, new ReplaceService.Query("a", false, false), null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void specialCharactersAreLiteral() {
        var pattern = ReplaceService.pattern(new ReplaceService.Query("(sic.)", false, false));
        assertThat(ReplaceService.replaceAll(pattern, "Disse (sic.) e $1.", "[sic]", false)).isEqualTo("Disse [sic] e $1.");
        assertThat(ReplaceService.followCase("Zé", "joão")).isEqualTo("João");
    }

    @Test
    void withoutAccentsSergioFindsSergioWithAccentKeepingTheCase() {
        var pattern = ReplaceService.pattern(new ReplaceService.Query("Sergio", false, true, true));
        assertThat(ReplaceService.replaceAll(pattern, "Sérgio, SÉRGIO e sergio; Sergiozinho não.", "Rafael", false))
                .isEqualTo("Rafael, RAFAEL e Rafael; Sergiozinho não.");
        // Diferenciando maiúsculas, a caixa da busca vale, mas o acento continua livre
        var exact = ReplaceService.pattern(new ReplaceService.Query("Sergio", true, true, true));
        assertThat(ReplaceService.replaceAll(exact, "Sérgio e sérgio", "Rafael", true)).isEqualTo("Rafael e sérgio");
    }

    @Test
    void theOverviewShowsEachFormAndWhatIsOutsideTheText() {
        UUID universe = UUID.randomUUID();
        Book book = Book.builder().id(bookId).ownerId(owner).universeId(universe)
                .synopsis("Sérgio herda um café.").build();
        when(bookService.require(owner, bookId)).thenReturn(book);
        Chapter one = chapter("A volta de Sergio", 1, doc(text("Sérgio riu.")), "Sérgio riu. SERGIO! Sérgio.");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one));
        UUID noteId = UUID.randomUUID();
        when(bookNotes.list(owner, bookId)).thenReturn(List.of(new BookNoteService.Note(noteId, bookId, "author",
                "Plano", "Sérgio descobre a carta.", null, false, null, null, null)));
        when(chapterNotes.findAllByChapterIdOrderByCreatedAtAsc(one.getId())).thenReturn(List.of());

        var overview = service.overview(owner, bookId, new ReplaceService.Query("sergio", false, true, true), null);

        assertThat(overview.forms()).extracting(ReplaceService.Form::text).containsExactly("Sérgio", "SERGIO", "Sergio");
        assertThat(overview.forms().getFirst().count()).isEqualTo(4);
        assertThat(overview.extras()).extracting(ReplaceService.Extra::kind).containsExactly("title", "synopsis", "note");
    }

    @Test
    void replacingAlsoInTitlesSynopsisAndNotes() {
        Book book = Book.builder().id(bookId).ownerId(owner).synopsis("Sérgio herda um café.").build();
        when(bookService.require(owner, bookId)).thenReturn(book);
        Chapter one = chapter("A volta de Sérgio", 1, doc(text("Sérgio riu.")), "");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one));
        when(chapterService.applyReplacement(any(), any(), any(), anyString())).thenAnswer(i -> i.getArgument(1));
        UUID noteId = UUID.randomUUID();
        when(bookNotes.list(owner, bookId)).thenReturn(List.of(new BookNoteService.Note(noteId, bookId, "author",
                null, "Sergio descobre a carta.", null, false, null, null, null)));
        ChapterNote note = ChapterNote.builder().id(UUID.randomUUID()).chapterId(one.getId()).body("Sérgio aqui?")
                .quote("Sérgio riu.").build();
        when(chapterNotes.findAllByChapterIdOrderByCreatedAtAsc(one.getId())).thenReturn(List.of(note));

        service.replace(owner, bookId, new ReplaceService.Query("sergio", false, true, true), "Rafael", List.of(one.getId()), true, true, null);

        verify(chapterService).rename(owner, one.getId(), "A volta de Rafael");
        verify(bookService).replaceSynopsis(owner, bookId, "Rafael herda um café.");
        verify(bookNotes).update(owner, noteId, null, "Rafael descobre a carta.", null);
        assertThat(note.getBody()).isEqualTo("Rafael aqui?");
        assertThat(note.getQuote()).isEqualTo("Rafael riu.");
        verify(chapterNotes).save(note);
    }

    @Test
    void linkingTurnsEachOccurrenceIntoAMentionOfTheSheetKeepingTheMarks() {
        UUID universe = UUID.randomUUID();
        UUID rafael = UUID.randomUUID();
        when(bookService.require(owner, bookId)).thenReturn(Book.builder().id(bookId).ownerId(owner)
                .universeId(universe).build());
        when(universes.entities(universe)).thenReturn(List.of(new com.booksmith.universe.api.Universes.KnownEntity(
                rafael, "character", "Rafael", List.of(), java.util.Map.of())));
        String bold = "{\"type\":\"text\",\"marks\":[{\"type\":\"bold\"}],\"text\":\"Então Sérgio riu de Sergio.\"}";
        Chapter one = chapter("Um", 1, doc(bold), "");
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(one));
        when(chapterService.applyReplacement(any(), any(), any(), anyString())).thenAnswer(i -> i.getArgument(1));

        var done = service.replace(owner, bookId, new ReplaceService.Query("sergio", false, true, true), "", null,
                false, false, new ReplaceService.Link(rafael, null));

        assertThat(done).extracting(ReplaceService.Replaced::count).containsExactly(2);
        ArgumentCaptor<JsonNode> saved = ArgumentCaptor.forClass(JsonNode.class);
        verify(chapterService).applyReplacement(eq(owner), eq(one), saved.capture(), anyString());
        JsonNode inline = saved.getValue().get("content").get(0).get("content");
        assertThat(inline).hasSize(5);
        assertThat(inline.get(0).get("text").asString()).isEqualTo("Então ");
        assertThat(inline.get(0).get("marks").get(0).get("type").asString()).isEqualTo("bold");
        assertThat(inline.get(1).get("type").asString()).isEqualTo("mention");
        assertThat(inline.get(1).get("attrs").get("id").asString()).isEqualTo(rafael.toString());
        assertThat(inline.get(1).get("attrs").get("label").asString()).isEqualTo("Rafael");
        assertThat(inline.get(2).get("text").asString()).isEqualTo(" riu de ");
        assertThat(inline.get(4).get("text").asString()).isEqualTo(".");
        // Uma ficha de outro universo não vale
        assertThatThrownBy(() -> service.replace(owner, bookId, new ReplaceService.Query("sergio", false, true, true),
                "", null, false, false, new ReplaceService.Link(UUID.randomUUID(), null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("replace_link_invalid"));
    }
}
