package com.booksmith.manuscript.internal;

import jakarta.persistence.EntityManager;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.PageDesign;
import com.booksmith.manuscript.events.ChapterSaved;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChapterService {

    /** Quantas versões a lista do histórico mostra (as mais recentes). */
    static final int VERSION_LIST_LIMIT = 100;

    private final BookService bookService;
    private final ChapterRepository chapterRepository;
    private final ChapterVersionRepository versionRepository;
    private final ChapterHistory history;
    private final WritingStatsService writingStats;
    private final JsonMapper jsonMapper;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final EntityManager entityManager;
    private final com.booksmith.manuscript.api.BookTypes bookTypes;

    @Transactional
    public ChapterWithBook create(UUID ownerId, UUID bookId, String title) {
        return create(ownerId, bookId, title, null);
    }

    /**
     * Capítulo novo. {@code clientId}: o id que o app gerou ao criar o capítulo sem internet; mandar de novo o mesmo
     * pedido (a rede caiu antes da resposta) devolve o capítulo que já existe, sem criar outro. Um id que já é de
     * outro livro (ou de outra pessoa) é recusado sem dizer de quem é.
     */
    @Transactional
    public ChapterWithBook create(UUID ownerId, UUID bookId, String title, UUID clientId) {
        Book book = bookService.require(ownerId, bookId);
        if (clientId != null) {
            Chapter existing = chapterRepository.findById(clientId).orElse(null);
            if (existing != null) {
                if (!existing.getBookId().equals(bookId) || existing.getDeletedAt() != null) {
                    throw ApiException.conflict("chapter_id_taken",
                            "Este capítulo não pôde ser criado. Tente de novo.", Map.of());
                }
                return new ChapterWithBook(existing, book);
            }
        }
        int position = chapterRepository.maxPosition(bookId) + 1;

        Chapter chapter = Chapter.builder()
                .id(clientId)
                .bookId(bookId)
                .position(position)
                // A unidade do tipo: "Capítulo 3", "Página 3", "Poema 3"; no diário, a data de hoje
                .title(title == null || title.isBlank() ? defaultTitle(book, position) : title.trim())
                .build();
        chapter.applyDocument(ManuscriptDocument.empty(jsonMapper));
        if (clientId == null) {
            return new ChapterWithBook(chapterRepository.save(chapter), book);
        }
        // Com o id já preenchido, o save do Spring Data tentaria um merge (procura e não acha): persist cria direto
        entityManager.persist(chapter);
        return new ChapterWithBook(chapter, book);
    }

    /** Capítulo junto com o livro: o editor precisa do idioma do livro (corretor ortográfico). */
    @Transactional(readOnly = true)
    public ChapterWithBook get(UUID ownerId, UUID chapterId) {
        Chapter chapter = require(ownerId, chapterId);
        return new ChapterWithBook(chapter, bookService.require(ownerId, chapter.getBookId()));
    }

    /**
     * Salva o conteúdo se {@code expectedVersion} for a versão atual. Se outro dispositivo salvou antes,
     * responde 409 com a versão atual, e o cliente decide como resolver sem perder texto (§9.1).
     * Antes de sobrescrever, o estado anterior pode virar uma versão do histórico (§9.2).
     */
    @Transactional
    public Chapter saveContent(UUID ownerId, UUID chapterId, long expectedVersion, JsonNode content) {
        return saveContent(ownerId, chapterId, expectedVersion, content, WritingStatsService.DEFAULT_ZONE);
    }

    /** Como acima; o saldo de palavras entra na meta do dia, no fuso {@code zone} de quem escreve. */
    @Transactional
    public Chapter saveContent(UUID ownerId, UUID chapterId, long expectedVersion, JsonNode content, ZoneId zone) {
        return saveContent(ownerId, chapterId, expectedVersion, content, zone, 0);
    }

    /**
     * Como acima, com as palavras que entraram sem o autor escrever desde o último salvamento (coladas, aceitas da
     * IA). Elas não contam para liberar o "Reescrever o capítulo inteiro".
     */
    @Transactional
    public Chapter saveContent(UUID ownerId, UUID chapterId, long expectedVersion, JsonNode content, ZoneId zone,
                               int foreignWords) {
        Chapter chapter = require(ownerId, chapterId);
        requireVersion(chapter, expectedVersion);

        ManuscriptDocument document = ManuscriptDocument.parse(content, jsonMapper);
        if (document.hash().equals(chapter.getContentHash())) {
            return chapter; // nada mudou: não gera versão nova nem evento
        }

        history.snapshotIfDue(chapter, document);
        int before = chapter.getWordCount();
        chapter.applyDocument(document);
        chapter.addForeignWords(foreignWords);
        Chapter saved = applyAndPublish(ownerId, chapter, document);
        writingStats.record(ownerId, saved.getWordCount() - before, foreignWords, zone);
        return saved;
    }

    @Transactional
    public Chapter rename(UUID ownerId, UUID chapterId, String title) {
        Chapter chapter = require(ownerId, chapterId);
        chapter.setTitle(title.trim());
        return chapterRepository.saveAndFlush(chapter);
    }

    /** Marca (ou desmarca) o capítulo como concluído. Não muda a versão: o editor aberto continua salvando. */
    @Transactional
    public Chapter setCompleted(UUID ownerId, UUID chapterId, boolean completed) {
        Chapter chapter = require(ownerId, chapterId);
        if (completed == (chapter.getCompletedAt() != null)) {
            return chapter;
        }
        chapterRepository.setCompletedAt(chapter.getId(), completed ? Instant.now(clock) : null);
        return require(ownerId, chapterId);
    }

    /**
     * A forma do poema deste capítulo (soneto, sextilha…), do catálogo do tipo do livro; null ou vazio tira a forma.
     * Não muda a versão: o editor aberto continua salvando.
     */
    @Transactional
    public Chapter setForm(UUID ownerId, UUID chapterId, String form) {
        Chapter chapter = require(ownerId, chapterId);
        String clean = form == null || form.isBlank() ? null : form.strip();
        if (clean != null) {
            Book book = bookService.require(ownerId, chapter.getBookId());
            if (book.getGenre() == null || bookTypes.of(book.getGenre().name()).form(clean).isEmpty()) {
                throw ApiException.unprocessable("form_invalid", "Essa forma não existe para o tipo deste livro.");
            }
        }
        chapterRepository.setForm(chapter.getId(), clean);
        return require(ownerId, chapterId);
    }

    public static final int MAX_PLAN = 2000;

    /** O que deve acontecer no capítulo; vazio tira. Não muda a versão. */
    @Transactional
    public Chapter setPlan(UUID ownerId, UUID chapterId, String plan) {
        Chapter chapter = require(ownerId, chapterId);
        chapterRepository.setPlan(chapter.getId(), cleanPlan(plan));
        return require(ownerId, chapterId);
    }

    /** O plano limpo: sem espaços nas pontas, null se vazio; 422 {@code plan_too_long} se passa do limite. */
    static String cleanPlan(String plan) {
        String clean = plan == null ? "" : plan.strip();
        if (clean.length() > MAX_PLAN) {
            throw ApiException.unprocessable("plan_too_long",
                    "O plano do capítulo passou de %d caracteres.".formatted(MAX_PLAN)).withArgs(MAX_PLAN);
        }
        return clean.isEmpty() ? null : clean;
    }

    static final int MAX_PART_TITLE = 120;

    /** Começa (ou renomeia) uma parte neste capítulo; {@code title} vazio ou null tira a parte. */
    @Transactional
    public Chapter setPart(UUID ownerId, UUID chapterId, String title) {
        Chapter chapter = require(ownerId, chapterId);
        String clean = title == null ? "" : title.strip();
        if (clean.length() > MAX_PART_TITLE) {
            throw ApiException.unprocessable("part_invalid",
                    "O nome da parte passou de %d caracteres.".formatted(MAX_PART_TITLE)).withArgs(MAX_PART_TITLE);
        }
        chapter.setPartTitle(clean.isEmpty() ? null : clean);
        return chapterRepository.saveAndFlush(chapter);
    }

    /**
     * O desenho da página no livro ilustrado (o padrão preenche o que falta). Muda a versão do capítulo, como
     * renomear: o editor manda pela mesma fila do salvamento automático.
     */
    @Transactional
    public Chapter setPage(UUID ownerId, UUID chapterId, PageDesign page) {
        Chapter chapter = require(ownerId, chapterId);
        PageDesign clean = page == null ? PageDesign.DEFAULT : page;
        // Imagem nova precisa ser da biblioteca do dono; a que já estava (mesmo se foi para a lixeira) continua valendo
        if (clean.imageId() != null && !clean.imageId().equals(pageOf(chapter).imageId())) {
            bookService.requireLibraryImage(ownerId, chapter.getBookId(), clean.imageId());
        }
        chapter.setPage(jsonMapper.writeValueAsString(clean));
        return chapterRepository.saveAndFlush(chapter);
    }

    /** Uma página do livro ilustrado para a tela de organizar: o desenho e os parágrafos do texto. */
    public record PagePreview(UUID id, String title, PageDesign page, List<String> paragraphs,
                              List<List<String>> blocks) {
    }

    static final int PREVIEW_PARAGRAPHS = 12;
    static final int PREVIEW_CHARS = 400;

    /** As páginas na ordem do livro, com o texto para a miniatura (sem buscar capítulo por capítulo). */
    @Transactional(readOnly = true)
    public List<PagePreview> pages(UUID ownerId, UUID bookId) {
        bookService.require(ownerId, bookId);
        return chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId).stream()
                .map(c -> {
                    List<List<String>> blocks = blocks(c.getContent());
                    return new PagePreview(c.getId(), c.getTitle(), pageOf(c),
                            blocks.stream().flatMap(List::stream).toList(), blocks);
                })
                .toList();
    }

    /** O texto de cada parágrafo e título (o resto, como notas de rodapé, fica de fora da miniatura). */
    static List<String> paragraphs(String json) {
        return blocks(json).stream().flatMap(List::stream).limit(PREVIEW_PARAGRAPHS).toList();
    }

    /** Os parágrafos de cada bloco de texto da página (a quebra de bloco, {@code sceneBreak}, separa os blocos). */
    static List<List<String>> blocks(String json) {
        List<List<String>> blocks = new java.util.ArrayList<>();
        List<String> out = new java.util.ArrayList<>();
        blocks.add(out);
        if (json == null || json.isBlank()) {
            return List.of(List.of());
        }
        int total = 0;
        for (JsonNode block : PAGE_READER.readTree(json).path("content")) {
            String type = block.path("type").asString("");
            if ("sceneBreak".equals(type)) {
                out = new java.util.ArrayList<>();
                blocks.add(out);
                continue;
            }
            if (total < PREVIEW_PARAGRAPHS && ("paragraph".equals(type) || "heading".equals(type))) {
                StringBuilder text = new StringBuilder();
                for (JsonNode inline : block.path("content")) {
                    if ("text".equals(inline.path("type").asString(""))) {
                        text.append(inline.path("text").asString(""));
                    }
                }
                String clean = text.toString().strip();
                if (!clean.isEmpty()) {
                    out.add(clean.length() > PREVIEW_CHARS ? clean.substring(0, PREVIEW_CHARS) + "…" : clean);
                    total++;
                }
            }
        }
        return blocks.stream().map(List::copyOf).toList();
    }

    /** O desenho guardado, ou o padrão. */
    public static PageDesign pageOf(Chapter chapter) {
        if (chapter.getPage() == null || chapter.getPage().isBlank()) {
            return PageDesign.DEFAULT;
        }
        return PAGE_READER.readValue(chapter.getPage(), PageDesign.class);
    }

    private static final JsonMapper PAGE_READER = JsonMapper.builder().build();

    /**
     * Vai para a lixeira por 30 dias (TrashService). Se o capítulo abria uma parte, ela passa para o capítulo
     * seguinte (a parte não some junto com um capítulo).
     */
    @Transactional
    public void delete(UUID ownerId, UUID chapterId) {
        Chapter chapter = require(ownerId, chapterId);
        if (chapter.getPartTitle() != null) {
            chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(chapter.getBookId()).stream()
                    .filter(c -> c.getPosition() > chapter.getPosition())
                    .findFirst()
                    .filter(next -> next.getPartTitle() == null)
                    .ifPresent(next -> next.setPartTitle(chapter.getPartTitle()));
        }
        chapter.setDeletedAt(Instant.now(clock));
    }

    /** {@code orderedIds} precisa conter exatamente os capítulos atuais do livro. */
    @Transactional
    public List<Chapter> reorder(UUID ownerId, UUID bookId, List<UUID> orderedIds) {
        bookService.require(ownerId, bookId);
        List<Chapter> chapters = chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId);

        var currentIds = new HashSet<UUID>();
        chapters.forEach(c -> currentIds.add(c.getId()));
        if (orderedIds.size() != chapters.size() || !currentIds.equals(new HashSet<>(orderedIds))) {
            throw ApiException.unprocessable("chapter_order_mismatch",
                    "A nova ordem precisa incluir todos os capítulos do livro, uma vez cada.");
        }

        Map<UUID, Chapter> byId = new java.util.HashMap<>();
        chapters.forEach(c -> byId.put(c.getId(), c));
        for (int i = 0; i < orderedIds.size(); i++) {
            byId.get(orderedIds.get(i)).setPosition(i + 1);
        }
        chapterRepository.flush();
        return orderedIds.stream().map(byId::get).toList();
    }

    // ===== Histórico de versões =====

    @Transactional(readOnly = true)
    public List<ChapterVersion> listVersions(UUID ownerId, UUID chapterId) {
        require(ownerId, chapterId);
        return versionRepository.findAllByChapterIdOrderByCreatedAtDesc(chapterId, PageRequest.of(0, VERSION_LIST_LIMIT));
    }

    @Transactional(readOnly = true)
    public ChapterVersion getVersion(UUID ownerId, UUID chapterId, UUID versionId) {
        require(ownerId, chapterId);
        return requireVersionOf(chapterId, versionId);
    }

    /** "Salvar versão": guarda o estado atual com um nome opcional. */
    @Transactional
    public ChapterVersion saveVersion(UUID ownerId, UUID chapterId, String label) {
        return history.snapshot(require(ownerId, chapterId), ChapterVersion.Reason.MANUAL, label);
    }

    /**
     * Volta o capítulo para uma versão antiga. O estado atual é guardado antes (BEFORE_RESTORE):
     * restaurar nunca apaga texto. Exige a versão atual no If-Match, como o autosave.
     */
    @Transactional
    public ChapterWithBook restoreVersion(UUID ownerId, UUID chapterId, UUID versionId, long expectedVersion) {
        Chapter chapter = require(ownerId, chapterId);
        requireVersion(chapter, expectedVersion);
        ChapterVersion version = requireVersionOf(chapterId, versionId);

        ManuscriptDocument document = ManuscriptDocument.parse(jsonMapper.readTree(version.getContent()), jsonMapper);
        Chapter result = chapter;
        if (!document.hash().equals(chapter.getContentHash())) {
            history.snapshot(chapter, ChapterVersion.Reason.BEFORE_RESTORE, null);
            result = applyAndPublish(ownerId, chapter, document);
        }
        return new ChapterWithBook(result, bookService.require(ownerId, result.getBookId()));
    }

    /**
     * Grava o texto trocado pelo "Buscar e trocar" (ReplaceService): guarda antes o estado atual como versão com
     * nome (para desfazer pelo histórico) e não conta as palavras na meta do dia (não foram escritas agora).
     */
    @Transactional
    Chapter applyReplacement(UUID ownerId, Chapter chapter, JsonNode content, String versionLabel) {
        ManuscriptDocument document = ManuscriptDocument.parse(content, jsonMapper);
        if (document.hash().equals(chapter.getContentHash())) {
            return chapter;
        }
        history.snapshot(chapter, ChapterVersion.Reason.MANUAL, versionLabel);
        return applyAndPublish(ownerId, chapter, document);
    }

    // ===== Internos =====

    private Chapter applyAndPublish(UUID ownerId, Chapter chapter, ManuscriptDocument document) {
        chapter.applyDocument(document);
        Chapter saved = chapterRepository.saveAndFlush(chapter);
        // A lista de livros é ordenada por atividade recente
        bookService.require(ownerId, saved.getBookId()).setUpdatedAt(Instant.now(clock));
        events.publishEvent(new ChapterSaved(saved.getId(), saved.getBookId(), ownerId,
                saved.getVersion(), saved.getContentHash(), Instant.now(clock)));
        return saved;
    }

    private static void requireVersion(Chapter chapter, long expectedVersion) {
        if (chapter.getVersion() != expectedVersion) {
            throw ApiException.conflict("chapter_version_conflict",
                    "Este capítulo foi alterado em outro dispositivo.",
                    Map.of("currentVersion", chapter.getVersion()));
        }
    }

    private ChapterVersion requireVersionOf(UUID chapterId, UUID versionId) {
        return versionRepository.findByIdAndChapterId(versionId, chapterId)
                .orElseThrow(() -> ApiException.notFound("version_not_found", "Versão não encontrada."));
    }

    private Chapter require(UUID ownerId, UUID chapterId) {
        Chapter chapter = chapterRepository.findByIdAndDeletedAtIsNull(chapterId)
                .orElseThrow(ChapterService::notFound);
        try {
            bookService.require(ownerId, chapter.getBookId());
        } catch (ApiException e) {
            throw notFound().causedBy(e);
        }
        return chapter;
    }

    public record ChapterWithBook(Chapter chapter, Book book) {
    }

    private static ApiException notFound() {
        return ApiException.notFound("chapter_not_found", "Capítulo não encontrado.");
    }

    /** O título de um capítulo novo sem título: a unidade do tipo e a posição, ou a data de hoje no diário. */
    String defaultTitle(Book book, int position) {
        var type = bookTypes.of(book.getGenre().name());
        String language = book.getLanguage() == null ? "pt-BR" : book.getLanguage().tag();
        if (type.datedUnit()) {
            java.time.LocalDate today = java.time.LocalDate.now(clock.withZone(ZoneId.of("America/Sao_Paulo")));
            return language.startsWith("en")
                    ? today.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", java.util.Locale.ENGLISH))
                    : today.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        }
        return type.unitIn(language) + " " + position;
    }
}
