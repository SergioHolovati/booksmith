package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.ImageStorage;
import com.booksmith.universe.api.Universes;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Agrupamentos: o livro avulso vira coleção, entra num grupo, sai dele levando as fichas que usa. */
class BookGroupServiceTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final BookRepository books = mock(BookRepository.class);
    private final ChapterRepository chapters = mock(ChapterRepository.class);
    private final Universes universes = mock(Universes.class);
    private final BookService bookService = new BookService(books, chapters, mock(ImageStorage.class), universes,
            Clock.systemUTC(), mapper);
    private final BookGroupService service = new BookGroupService(books, chapters, bookService, universes, mapper);

    private final UUID owner = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();
    private final Book book = Book.builder().id(UUID.randomUUID()).ownerId(owner).title("Matemática 1")
            .universeId(groupId).build();

    BookGroupServiceTest() {
        when(books.findByIdAndOwnerIdAndDeletedAtIsNull(book.getId(), owner)).thenReturn(Optional.of(book));
        when(universes.kindOf(eq(owner), any())).thenReturn("book");
        when(universes.nameOf(eq(owner), any())).thenReturn("Matemática 1");
    }

    @Test
    void aStandaloneBookBecomesACollectionInPlace() {
        service.makeGroup(owner, book.getId(), "collection", "Matemática", List.of());

        verify(universes).regroup(owner, groupId, "collection", "Matemática");
        verify(universes, never()).createForBook(any(), any());
        assertThat(book.getUniverseId()).isEqualTo(groupId);
    }

    @Test
    void aGroupNeedsAKnownKindAndAName() {
        assertThatThrownBy(() -> service.makeGroup(owner, book.getId(), "saga", "X", List.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("universe_kind_invalid"));
        assertThatThrownBy(() -> service.makeGroup(owner, book.getId(), "series", " ", List.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("universe_invalid"));
    }

    @Test
    void leavingAloneTurnsTheGroupBackIntoTheBooksNotebook() {
        service.leave(owner, book.getId(), List.of());

        verify(universes).regroup(owner, groupId, "book", "Matemática 1");
        assertThat(book.getUniverseId()).isEqualTo(groupId);
    }

    @Test
    void leavingASharedGroupCopiesTheChosenSheetsAndPointsTheMentionsToTheCopies() {
        UUID lia = UUID.randomUUID();
        UUID copy = UUID.randomUUID();
        UUID notebook = UUID.randomUUID();
        when(books.countByUniverseIdAndIdNotAndDeletedAtIsNull(groupId, book.getId())).thenReturn(1L);
        when(universes.createForBook(owner, "Matemática 1")).thenReturn(notebook);
        when(universes.copyEntities(eq(owner), eq(groupId), eq(notebook), anyCollection())).thenReturn(Map.of(lia, copy));
        Chapter chapter = Chapter.builder().id(UUID.randomUUID()).bookId(book.getId()).position(1).version(1)
                .content("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"id\":\"b_um01\"},"
                        + "\"content\":[{\"type\":\"mention\",\"attrs\":{\"id\":\"" + lia
                        + "\",\"kind\":\"character\",\"label\":\"Lia\"}}]}]}")
                .contentText("Lia").build();
        when(chapters.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(book.getId())).thenReturn(List.of(chapter));

        service.leave(owner, book.getId(), List.of(lia));

        assertThat(book.getUniverseId()).isEqualTo(notebook);
        assertThat(chapter.getContent()).contains(copy.toString()).doesNotContain(lia.toString());
    }

    @Test
    void joiningAnotherBooksNotebookIsRefused() {
        UUID other = UUID.randomUUID();
        when(universes.kindOf(owner, other)).thenReturn("book");

        assertThatThrownBy(() -> service.join(owner, book.getId(), other))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("group_is_book"));
    }

    @Test
    void aSheetAppearsByMentionOrByNameAsAWholeWord() {
        UUID id = UUID.randomUUID();
        var lia = new Universes.KnownEntity(id, "character", "Lia", List.of("Li"), Map.of());
        Chapter byName = Chapter.builder().content("{}").contentText("Então Lia chegou.").build();
        Chapter partOfAWord = Chapter.builder().content("{}").contentText("Liana e Liberdade.").build();
        Chapter byMention = Chapter.builder().content("{\"id\":\"" + id + "\"}").contentText("").build();

        assertThat(BookGroupService.appears(lia, List.of(byName))).isTrue();
        assertThat(BookGroupService.appears(lia, List.of(partOfAWord))).isFalse();
        assertThat(BookGroupService.appears(lia, List.of(byMention))).isTrue();
    }
}
