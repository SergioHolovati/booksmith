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
    private final ReplaceService service = new ReplaceService(bookService, chapterRepository, chapterService, mapper);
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
}
