package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.events.ChapterSaved;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChapterServiceTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final BookService bookService = mock(BookService.class);
    private final ChapterRepository chapterRepository = mock(ChapterRepository.class);
    private final ChapterVersionRepository versionRepository = mock(ChapterVersionRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-06T12:00:00Z"), ZoneOffset.UTC);
    private final ChapterHistory history = new ChapterHistory(versionRepository, clock);

    private final WritingStatsService writingStats = mock(WritingStatsService.class);
    private final jakarta.persistence.EntityManager entityManager = mock(jakarta.persistence.EntityManager.class);
    private final ChapterService service = new ChapterService(bookService, chapterRepository, versionRepository,
            history, writingStats, mapper, events, clock, entityManager, new BookTypeCatalog(mapper));

    private final UUID ownerId = UUID.randomUUID();
    private final UUID bookId = UUID.randomUUID();
    private Chapter chapter;

    @BeforeEach
    void setUp() {
        chapter = Chapter.builder().id(UUID.randomUUID()).bookId(bookId).position(1).title("Capítulo 1").version(3).build();
        chapter.applyDocument(ManuscriptDocument.empty(mapper));

        when(chapterRepository.findByIdAndDeletedAtIsNull(chapter.getId())).thenReturn(Optional.of(chapter));
        when(bookService.require(ownerId, bookId)).thenReturn(Book.builder().id(bookId).ownerId(ownerId).build());
        when(chapterRepository.saveAndFlush(any(Chapter.class))).thenAnswer(invocation -> {
            Chapter saved = invocation.getArgument(0);
            saved.setVersion(saved.getVersion() + 1); // o que o Hibernate faz no flush
            return saved;
        });
        when(versionRepository.save(any(ChapterVersion.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private JsonNode doc(String text) {
        return mapper.readTree("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},
                  "content":[{"type":"text","text":"%s"}]}]}""".formatted(text));
    }

    @Test
    void chapterCreatedOfflineKeepsTheIdFromTheApp() {
        UUID clientId = UUID.randomUUID();
        when(chapterRepository.findById(clientId)).thenReturn(Optional.empty());

        Chapter created = service.create(ownerId, bookId, "Escrito no ônibus", clientId).chapter();

        assertThat(created.getId()).isEqualTo(clientId);
        assertThat(created.getTitle()).isEqualTo("Escrito no ônibus");
        verify(entityManager).persist(created);
        verify(chapterRepository, never()).save(any());
    }

    @Test
    void sendingTheSameOfflineChapterAgainDoesNotCreateAnother() {
        when(chapterRepository.findById(chapter.getId())).thenReturn(Optional.of(chapter));

        Chapter again = service.create(ownerId, bookId, "Outro título", chapter.getId()).chapter();

        assertThat(again).isSameAs(chapter);
        verify(entityManager, never()).persist(any());
        verify(chapterRepository, never()).save(any());
    }

    @Test
    void idThatBelongsToAnotherBookIsRefused() {
        Chapter elsewhere = Chapter.builder().id(UUID.randomUUID()).bookId(UUID.randomUUID()).position(1).build();
        when(chapterRepository.findById(elsewhere.getId())).thenReturn(Optional.of(elsewhere));

        assertThatThrownBy(() -> service.create(ownerId, bookId, null, elsewhere.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCode()).isEqualTo("chapter_id_taken");
                });
        verify(entityManager, never()).persist(any());
    }

    @Test
    void withoutIdTheServerStillGeneratesIt() {
        when(chapterRepository.save(any(Chapter.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(ownerId, bookId, null);

        verify(chapterRepository).save(any(Chapter.class));
        verify(entityManager, never()).persist(any());
    }

    @Test
    void savingOverExistingTextKeepsThePreviousStateInHistory() {
        service.saveContent(ownerId, chapter.getId(), 3, doc("Primeira versão do texto"));
        // Capítulo vazio não gera versão
        verify(versionRepository, never()).save(any());

        service.saveContent(ownerId, chapter.getId(), 4, doc("Texto reescrito por completo"));

        ArgumentCaptor<ChapterVersion> captor = ArgumentCaptor.forClass(ChapterVersion.class);
        verify(versionRepository).save(captor.capture());
        assertThat(captor.getValue().getReason()).isEqualTo(ChapterVersion.Reason.AUTOMATIC);
        assertThat(captor.getValue().getContent()).contains("Primeira versão do texto");
        assertThat(captor.getValue().getChapterVersion()).isEqualTo(4);
    }

    @Test
    void restoreBringsBackOldContentAndKeepsCurrentStateFirst() {
        service.saveContent(ownerId, chapter.getId(), 3, doc("Texto atual"));
        var old = ManuscriptDocument.parse(doc("Texto antigo"), mapper);
        var version = ChapterVersion.builder().id(UUID.randomUUID()).chapterId(chapter.getId())
                .content(old.json()).wordCount(old.wordCount()).createdAt(Instant.now(clock)).build();
        when(versionRepository.findByIdAndChapterId(version.getId(), chapter.getId())).thenReturn(Optional.of(version));

        var restored = service.restoreVersion(ownerId, chapter.getId(), version.getId(), 4);

        assertThat(restored.chapter().getContentText()).isEqualTo("Texto antigo");
        assertThat(restored.chapter().getVersion()).isEqualTo(5);
        ArgumentCaptor<ChapterVersion> captor = ArgumentCaptor.forClass(ChapterVersion.class);
        verify(versionRepository, atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).anySatisfy(v -> {
            assertThat(v.getReason()).isEqualTo(ChapterVersion.Reason.BEFORE_RESTORE);
            assertThat(v.getContent()).contains("Texto atual");
        });
    }

    @Test
    void restoreWithStaleVersionIsAConflict() {
        assertThatThrownBy(() -> service.restoreVersion(ownerId, chapter.getId(), UUID.randomUUID(), 1))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void versionOfAnotherChapterIsNotFound() {
        when(versionRepository.findByIdAndChapterId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getVersion(ownerId, chapter.getId(), UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("version_not_found"));
    }

    @Test
    void deletingTheChapterThatOpensAPartPassesThePartToTheNextOne() {
        chapter.setPartTitle("Parte I");
        Chapter next = Chapter.builder().id(UUID.randomUUID()).bookId(bookId).position(2).title("Capítulo 2").build();
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)).thenReturn(List.of(chapter, next));

        service.delete(ownerId, chapter.getId());

        assertThat(next.getPartTitle()).isEqualTo("Parte I");
        assertThat(chapter.getDeletedAt()).isNotNull();
    }

    @Test
    void thePoemFormComesFromTheTypeOfTheBookAndDoesNotChangeTheVersion() {
        when(bookService.require(ownerId, bookId))
                .thenReturn(Book.builder().id(bookId).ownerId(ownerId).genre(BookGenre.CORDEL).build());

        service.setForm(ownerId, chapter.getId(), " sextilha ");
        verify(chapterRepository).setForm(chapter.getId(), "sextilha");
        service.setForm(ownerId, chapter.getId(), "");
        verify(chapterRepository).setForm(chapter.getId(), null);
        // soneto é da poesia, não do cordel
        assertThatThrownBy(() -> service.setForm(ownerId, chapter.getId(), "soneto"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("form_invalid"));
        verify(chapterRepository, never()).saveAndFlush(any(Chapter.class));
    }

    @Test
    void partNameIsTrimmedEmptyRemovesItAndTooLongIsRefused() {
        assertThat(service.setPart(ownerId, chapter.getId(), "  Parte II  ").getPartTitle()).isEqualTo("Parte II");
        assertThat(service.setPart(ownerId, chapter.getId(), " ").getPartTitle()).isNull();
        assertThatThrownBy(() -> service.setPart(ownerId, chapter.getId(), "x".repeat(121)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("part_invalid"));
    }

    @Test
    void savesContentAndPublishesEvent() {
        var content = mapper.readTree("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},
                  "content":[{"type":"text","text":"Era uma vez"}]}]}""");

        Chapter saved = service.saveContent(ownerId, chapter.getId(), 3, content);

        assertThat(saved.getVersion()).isEqualTo(4);
        assertThat(saved.getWordCount()).isEqualTo(3);
        assertThat(saved.getContentText()).isEqualTo("Era uma vez");
        verify(events).publishEvent(any(ChapterSaved.class));
        // As 3 palavras novas entram na meta do dia
        verify(writingStats).record(ownerId, 3, 0, WritingStatsService.DEFAULT_ZONE);
    }

    @Test
    void rejectsStaleVersionWithCurrentVersion() {
        var content = mapper.readTree(chapter.getContent());

        assertThatThrownBy(() -> service.saveContent(ownerId, chapter.getId(), 2, content))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getProperties()).containsEntry("currentVersion", 3L);
                });
        verify(chapterRepository, never()).saveAndFlush(any());
    }

    @Test
    void unchangedContentDoesNotCreateNewVersion() {
        Chapter result = service.saveContent(ownerId, chapter.getId(), 3, mapper.readTree(chapter.getContent()));

        assertThat(result.getVersion()).isEqualTo(3);
        verify(chapterRepository, never()).saveAndFlush(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void getReturnsChapterWithItsBookForTheEditorLanguage() {
        when(bookService.require(ownerId, bookId))
                .thenReturn(Book.builder().id(bookId).ownerId(ownerId).language(BookLanguage.EN).build());

        var view = service.get(ownerId, chapter.getId());

        assertThat(view.chapter()).isSameAs(chapter);
        assertThat(view.book().getLanguage()).isEqualTo(BookLanguage.EN);
    }

    @Test
    void chapterOfAnotherUserLooksLikeNotFound() {
        UUID intruder = UUID.randomUUID();
        when(bookService.require(intruder, bookId)).thenThrow(ApiException.notFound("book_not_found", "x"));

        assertThatThrownBy(() -> service.get(intruder, chapter.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("chapter_not_found"));
    }

    @Test
    void reorderRequiresExactlyTheCurrentChapters() {
        Chapter second = Chapter.builder().id(UUID.randomUUID()).bookId(bookId).position(2).build();
        when(chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId))
                .thenReturn(List.of(chapter, second));

        assertThatThrownBy(() -> service.reorder(ownerId, bookId, List.of(second.getId())))
                .isInstanceOf(ApiException.class);

        var reordered = service.reorder(ownerId, bookId, List.of(second.getId(), chapter.getId()));
        assertThat(reordered).extracting(Chapter::getPosition).containsExactly(1, 2);
        assertThat(second.getPosition()).isEqualTo(1);
        assertThat(chapter.getPosition()).isEqualTo(2);
    }

    @org.junit.jupiter.api.Test
    void pagePreviewTakesTheTextOfParagraphsAndHeadings() {
        String doc = """
                {"type":"doc","content":[
                  {"type":"heading","attrs":{"level":2},"content":[{"type":"text","text":"Título"}]},
                  {"type":"paragraph","content":[{"type":"text","text":"Que não consigo "},
                    {"type":"text","marks":[{"type":"bold"}],"text":"pensar"},
                    {"type":"footnote","attrs":{"text":"nota"}}]},
                  {"type":"paragraph"},
                  {"type":"sceneBreak"}]}""";
        org.assertj.core.api.Assertions.assertThat(ChapterService.paragraphs(doc))
                .containsExactly("Título", "Que não consigo pensar");
        org.assertj.core.api.Assertions.assertThat(ChapterService.paragraphs(null)).isEmpty();
        String longText = "a".repeat(ChapterService.PREVIEW_CHARS + 50);
        org.assertj.core.api.Assertions.assertThat(ChapterService.paragraphs(
                        "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\""
                                + longText + "\"}]}]}").getFirst())
                .hasSize(ChapterService.PREVIEW_CHARS + 1).endsWith("…");
    }

    @org.junit.jupiter.api.Test
    void pagePreviewSplitsTheTextIntoBlocks() {
        String doc = """
                {"type":"doc","content":[
                  {"type":"paragraph","content":[{"type":"text","text":"Um"}]},
                  {"type":"sceneBreak"},
                  {"type":"paragraph","content":[{"type":"text","text":"Dois"}]},
                  {"type":"paragraph","content":[{"type":"text","text":"Três"}]}]}""";
        org.assertj.core.api.Assertions.assertThat(ChapterService.blocks(doc))
                .containsExactly(java.util.List.of("Um"), java.util.List.of("Dois", "Três"));
        org.assertj.core.api.Assertions.assertThat(ChapterService.blocks(null)).containsExactly(java.util.List.of());
    }

    @Test
    void pageWithSomeoneElsesIllustrationIsRefusedBeforeSaving() {
        String foreign = UUID.randomUUID().toString();
        org.mockito.Mockito.doThrow(ApiException.unprocessable("page_image_not_found", "fora"))
                .when(bookService).requireLibraryImage(ownerId, bookId, foreign);
        com.booksmith.manuscript.api.PageDesign page = new com.booksmith.manuscript.api.PageDesign(foreign, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null);

        assertThatThrownBy(() -> service.setPage(ownerId, chapter.getId(), page))
                .isInstanceOf(ApiException.class).hasMessageContaining("fora");
        verify(chapterRepository, never()).saveAndFlush(any());
    }

    @Test
    void thePlanIsTrimmedEmptyMeansNoneAndTooLongIsRefused() {
        org.assertj.core.api.Assertions.assertThat(ChapterService.cleanPlan("  Lia acha a carta.  ")).isEqualTo("Lia acha a carta.");
        org.assertj.core.api.Assertions.assertThat(ChapterService.cleanPlan("   ")).isNull();
        org.assertj.core.api.Assertions.assertThat(ChapterService.cleanPlan(null)).isNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ChapterService.cleanPlan("a".repeat(ChapterService.MAX_PLAN + 1)))
                .isInstanceOfSatisfying(com.booksmith.common.error.ApiException.class,
                        e -> org.assertj.core.api.Assertions.assertThat(e.getCode()).isEqualTo("plan_too_long"));
    }
}
