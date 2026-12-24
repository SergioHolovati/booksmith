package com.booksmith.assist.internal;

import com.booksmith.assist.internal.IdeaModel.Finding;
import com.booksmith.assist.internal.Prompts.Section;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.BookNotes;
import com.booksmith.manuscript.api.BookTypes;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.manuscript.api.Manuscripts.Block;
import com.booksmith.manuscript.api.Manuscripts.BookText;
import com.booksmith.manuscript.api.Manuscripts.ChapterText;
import com.booksmith.universe.api.Universes;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Revisão do capítulo pela IA (§4.11 do produto): ortografia e gramática, furos de roteiro, erros de
 * continuidade e sugestões de melhoria no enredo. A IA aponta, o autor decide: nada muda no texto sozinho.
 * <p>
 * O capítulo vai em partes, para caber no modelo local: o app pede a primeira, recebe {@code nextBlock} e pede a
 * seguinte, mostrando o andamento. Cada apontamento é conferido: o trecho citado precisa existir no capítulo
 * (senão, na ortografia, é descartado; nos outros, fica sem trecho), e ganha o id do bloco onde está.
 */
@Service
public class ReviewService {

    /** "Melhorar o capítulo": a IA reescreve os parágrafos e o autor aprova um por um. Roda sozinho. */
    static final String REWRITE = "rewrite";
    /**
     * "Reescrever o capítulo inteiro" (planos pagos, modelo mais preciso): o capítulo todo numa chamada, no tom e com
     * o que o autor pediu. Roda sozinho, com a própria rodada e limite semanal.
     */
    static final String CHAPTER = "chapter";
    /** As revisões e o nome de cada uma no registro de uso. */
    static final Map<String, String> CHECKS = Map.of(
            "format", "formatação", "spelling", "ortografia", "style", "frases e estilo",
            "holes", "furos de roteiro", "continuity", "continuidade", "improvements", "melhorias no enredo",
            REWRITE, "melhorar o capítulo", CHAPTER, "reescrever o capítulo");
    /** As revisões que usam o modelo mais preciso quando a rodada é precisa (plano pago, dentro do limite). */
    static final Set<String> PRECISE_CHECKS = Set.of("holes", "continuity");
    /**
     * As revisões que precisam de prova: o apontamento traz o trecho do material ou do capítulo que o sustenta, e o
     * servidor confere se o trecho existe. Sem prova conferida, o apontamento cai (a IA não inventa contradição).
     */
    static final Set<String> PROVED_CHECKS = Set.of("holes", "continuity");
    /** O tamanho da prova que acompanha o apontamento. */
    static final int MAX_EVIDENCE = 300;
    /** Palavras escritas pelo autor no capítulo para liberar a reescrita inteira. */
    static final int CHAPTER_MIN_OWN_WORDS = 1_000;
    /** O maior capítulo que a reescrita inteira aceita (a resposta precisa caber numa chamada). */
    static final int CHAPTER_MAX_CHARS = 60_000;
    /** Tom, o que acrescentar e orientações livres: o tamanho de cada campo do pedido. */
    static final int MAX_TONE = 200;
    static final int MAX_WISH = 1_000;
    /** Material da reescrita inteira: fichas e nomes, sem o resto do livro (custo). */
    static final int CHAPTER_MATERIAL = 20_000;
    /** Na reescrita, a resposta tem o tamanho do trecho: partes menores, para caber e não demorar. */
    static final int REWRITE_PART = 6_000;
    /** O pedido do autor ("mais enxuto", "mais tensão"). */
    static final int MAX_REQUEST = 300;
    /** Tamanho de cada parte do capítulo: a ortografia olha de perto, as outras precisam de mais texto. */
    static final int SPELLING_PART = 3_500;
    static final int STYLE_PART = 6_000;
    /** Furos, continuidade e melhorias: o capítulo quase sempre numa parte só, com o livro todo de contexto. */
    static final int STORY_PART = 30_000;
    /** Material de contexto em cada pedido (cabe com o trecho no contexto do modelo local). */
    static final int SPELLING_MATERIAL = 2_000;
    /** As revisões do tipo que olham só o trecho: os nomes e a nota do tipo, com folga. */
    static final int OWN_LOCAL_MATERIAL = 4_000;
    static final int STORY_MATERIAL = 200_000;
    /** O resto do livro no material: inteiro quando cabe; senão, o começo de cada capítulo. */
    static final int BOOK_CONTEXT = 160_000;
    static final int MAX_FINDINGS = 15;
    static final int MAX_QUOTE = 300;
    static final int MAX_PROBLEM = 900;
    static final int MAX_SUGGESTION = 600;

    private final AiUsage usage;
    private final Manuscripts manuscripts;
    private final Universes universes;
    private final BookNotes notes;
    private final BookTypes types;

    public ReviewService(AiUsage usage, Manuscripts manuscripts, Universes universes, BookNotes notes,
                         BookTypes types) {
        this.notes = notes;
        this.types = types;
        this.usage = usage;
        this.manuscripts = manuscripts;
        this.universes = universes;
    }

    /**
     * @param check     {@code spelling}, {@code holes}, {@code continuity} ou {@code improvements}
     * @param fromBlock o bloco onde começa a parte pedida ({@code nextBlock} da resposta anterior); vazio = a
     *                  primeira
     */
    public record Request(UUID bookId, UUID chapterId, String check, String fromBlock, UUID runId, String request,
                          String tone, String additions, String notes) {

        public Request(UUID bookId, UUID chapterId, String check, String fromBlock, UUID runId, String request) {
            this(bookId, chapterId, check, fromBlock, runId, request, null, null, null);
        }

        public Request(UUID bookId, UUID chapterId, String check, String fromBlock, UUID runId) {
            this(bookId, chapterId, check, fromBlock, runId, null);
        }

        public Request(UUID bookId, UUID chapterId, String check, String fromBlock) {
            this(bookId, chapterId, check, fromBlock, null, null);
        }
    }

    /**
     * Abrir a revisão com IA de um capítulo.
     *
     * @param kind {@code rewrite} abre o "Melhorar o capítulo"; {@code chapter}, o "Reescrever o capítulo inteiro";
     *             vazio, as cinco revisões
     */
    public record StartRequest(UUID bookId, UUID chapterId, String kind) {

        public StartRequest(UUID bookId, UUID chapterId) {
            this(bookId, chapterId, null);
        }
    }

    /**
     * @param runId            vai em cada chamada das revisões com IA ({@link Request#runId()})
     * @param precise          furos e continuidade (ou a reescrita inteira) com o modelo mais preciso
     * @param preciseRemaining quantas ainda restam com ele nos últimos 7 dias, depois desta
     */
    public record StartResult(UUID runId, int remaining, boolean precise, int preciseRemaining) {

        public StartResult(UUID runId, int remaining) {
            this(runId, remaining, false, 0);
        }
    }

    /**
     * O que o app mostra antes de abrir: quantas revisões precisas e reescritas inteiras restam na semana, o limite
     * do plano e as palavras escritas pelo autor no capítulo (a reescrita inteira pede {@code minOwnWords}).
     */
    public record Allowance(int preciseRemaining, int preciseLimit, int chapterRemaining, int chapterLimit,
                            int ownWords, int minOwnWords) {
    }

    /** As revisões que usam a IA (a formatação é por regras). */
    static final List<String> AI_CHECKS = List.of("spelling", "style", "holes", "continuity", "improvements");
    /** Folga de chamadas na revisão aberta, para repetir uma parte que falhou. */
    static final int RETRY_CALLS = 3;

    /**
     * @param blockId o bloco do capítulo onde está o trecho, ou null se o apontamento é do capítulo todo
     * @param fix     a sugestão pode substituir o trecho direto ("Corrigir" no app)
     * @param kind    a regra da formatação ({@code dialogue}, {@code capital}, {@code honorific}, {@code tag}),
     *                para o app marcar e corrigir em lote; null nas revisões da IA
     */
    public record Item(String blockId, String quote, String problem, String suggestion, boolean fix, String kind) {

        public Item(String blockId, String quote, String problem, String suggestion, boolean fix) {
            this(blockId, quote, problem, suggestion, fix, null);
        }
    }

    /**
     * @param nextBlock  onde começa a próxima parte; null quando o capítulo acabou
     * @param paragraphs na reescrita inteira, o capítulo novo (um parágrafo por item); vazio nas outras
     * @param summary    na reescrita inteira, o que mudou
     */
    public record Result(List<Item> findings, String nextBlock, int part, int parts, int remaining, String provider,
                         String model, boolean local, List<String> paragraphs, String summary) {

        public Result(List<Item> findings, String nextBlock, int part, int parts, int remaining, String provider,
                      String model, boolean local) {
            this(findings, nextBlock, part, parts, remaining, provider, model, local, List.of(), null);
        }
    }

    /** "Revisão de ortografia: capítulo 3 (O farol), parte 1 de 2"; "Capítulo melhorado pela IA: capítulo 3…". */
    static String noteTitle(String check, ChapterText chapter, int index, int parts) {
        return noteTitle(check, CHECKS.get(check), chapter, index, parts);
    }

    /** {@code label}: o nome da revisão em português (as do tipo vêm do catálogo). */
    static String noteTitle(String check, String label, ChapterText chapter, int index, int parts) {
        boolean en = com.booksmith.common.i18n.AppLocale.EN.equals(com.booksmith.common.i18n.AppLocale.current());
        String name = chapter.title() == null || chapter.title().isBlank() ? "" : " (" + chapter.title().strip() + ")";
        String part = parts > 1 ? (en ? ", part " : ", parte ") + (index + 1) + (en ? " of " : " de ") + parts : "";
        String kind = REWRITE.equals(check)
                ? (en ? "Improved by AI: chapter " : "Capítulo melhorado pela IA: capítulo ")
                : CHAPTER.equals(check)
                ? (en ? "Rewritten by AI: chapter " : "Capítulo reescrito pela IA: capítulo ")
                : (en ? "Review (" + check + "): chapter " : "Revisão de " + label + ": capítulo ");
        return kind + chapter.position() + name + part;
    }

    /** Cada apontamento: o trecho, o problema e a sugestão. */
    static String noteBody(List<Item> items) {
        boolean en = com.booksmith.common.i18n.AppLocale.EN.equals(com.booksmith.common.i18n.AppLocale.current());
        StringBuilder out = new StringBuilder();
        for (Item item : items) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            if (item.quote() != null && !item.quote().isBlank()) {
                out.append("“").append(item.quote().strip()).append("”\n");
            }
            out.append(item.problem() == null ? "" : item.problem().strip());
            if (item.suggestion() != null && !item.suggestion().isBlank()) {
                out.append("\n").append(en ? "Suggestion: " : "Sugestão: ").append(item.suggestion().strip());
            }
        }
        return out.toString();
    }

    public Result review(UUID ownerId, Request request) {
        String check = request.check();
        if (check == null || check.isBlank()) {
            throw invalid("Tipo de revisão desconhecido.");
        }
        if (request.bookId() == null || request.chapterId() == null) {
            throw invalid("Diga qual capítulo revisar.");
        }
        boolean rules = "format".equals(check);
        BookText book = manuscripts.bookText(ownerId, request.bookId());
        BookTypes.BookType type = types.of(book.genre());
        // As de código valem em qualquer tipo (o app antigo ainda pede); as próprias, só no tipo delas
        BookTypes.Review own = CHECKS.containsKey(check) ? null : type.review(check)
                .filter(r -> !r.builtIn())
                .orElseThrow(() -> invalid("Tipo de revisão desconhecido."));
        ChapterText chapter = chapter(book, request.chapterId());
        if (CHAPTER.equals(check)) {
            return rewriteChapter(ownerId, request, book, chapter);
        }
        List<List<Block>> parts = parts(chapter.blocks(), own == null ? partSize(check) : partSize(own));
        if (parts.isEmpty()) {
            throw ApiException.unprocessable("chapter_empty", "O capítulo ainda não tem texto para revisar.");
        }
        ReviewRun run = null;
        if (!rules) {
            // A cota foi gasta ao abrir a revisão: aqui só confere a revisão aberta e conta a chamada
            run = usage.useReview(ownerId, request.runId(), chapter.chapterId());
            if (CHAPTER.equals(run.getKind())) {
                throw runInvalid();
            }
        }
        if (rules) {
            // Formatação: regras, sem IA e sem gastar a cota; o capítulo todo de uma vez, comparado com o livro
            return new Result(FormatChecks.check(book, chapter), null, 1, 1,
                    usage.enabled() ? usage.remaining(ownerId) : 0, "regras", "", true);
        }
        int index = partIndex(parts, request.fromBlock());
        List<Block> part = parts.get(index);

        String label = "o capítulo " + chapter.position()
                + (chapter.title() == null || chapter.title().isBlank() ? "" : " (\"" + chapter.title() + "\")")
                + (parts.size() > 1 ? ", parte " + (index + 1) + " de " + parts.size() : "");
        if (REWRITE.equals(check)) {
            return rewrite(ownerId, request, book, chapter, parts, index, label);
        }
        boolean local = own == null ? "spelling".equals(check) || "style".equals(check) : !own.book();
        List<Section> material = new ArrayList<>(local ? spellingMaterial(book)
                : storyMaterial(ownerId, request.bookId(), book, chapter));
        // A forma escolhida para o poema vem logo depois da nota do tipo: a IA confere por ela, não adivinha
        type.form(chapter.form()).ifPresent(form -> material.add(Math.min(1, material.size()),
                Section.of("Forma deste poema: " + form.label().get("pt"), form.rule())));
        int budget = local ? (own == null ? SPELLING_MATERIAL : OWN_LOCAL_MATERIAL) : STORY_MATERIAL;
        // As revisões de história leem o mesmo material e o mesmo trecho: o começo do pedido vai para o cache
        IdeaModel.Prompt asked = own == null
                ? Prompts.review(check, label, material, budget, render(part), !local)
                : Prompts.reviewTask(own.task(), own.max(), label, material, budget, render(part), !local);

        boolean precise = run != null && run.isPrecise() && "review".equals(run.getKind())
                && (PRECISE_CHECKS.contains(check) || own != null && own.book());
        IdeaModel model = precise ? usage.model().precise() : usage.model();
        // Na revisão precisa, a IA pensa antes de apontar: menos furo inventado, mais furo real
        IdeaModel.Prompt prompt = precise ? asked.thinking() : asked;
        boolean proved = !local && (own != null || PROVED_CHECKS.contains(check));
        List<Item> items = usage.run(ownerId, "review", check, "review",
                () -> locate(model.findings(prompt), part, check, proved ? prompt.user() : null), List::size);
        String next = index + 1 < parts.size() ? parts.get(index + 1).getFirst().blockId() : null;
        if (!items.isEmpty()) {
            notes.saveAi(ownerId, request.bookId(), BookNotes.REVIEW,
                    noteTitle(check, own == null ? CHECKS.get(check) : own.label().get("pt"), chapter, index,
                            parts.size()),
                    noteBody(items), chapter.chapterId());
        }
        return new Result(items, next, index + 1, parts.size(), usage.remaining(ownerId), model.provider(),
                model.model(), model.local());
    }

    /**
     * Abre a revisão com IA do capítulo: gasta um uso da cota e devolve o id que vai nas chamadas. O limite de
     * chamadas é o número de partes das cinco revisões, com folga para repetir.
     */
    public StartResult start(UUID ownerId, StartRequest request) {
        if (request.bookId() == null || request.chapterId() == null) {
            throw invalid("Diga qual capítulo revisar.");
        }
        BookText book = manuscripts.bookText(ownerId, request.bookId());
        ChapterText chapter = chapter(book, request.chapterId());
        if (CHAPTER.equals(request.kind())) {
            return startChapter(ownerId, request.bookId(), chapter);
        }
        int calls = REWRITE.equals(request.kind())
                ? parts(chapter.blocks(), REWRITE_PART).size()
                : types.of(book.genre()).reviews().stream()
                .mapToInt(r -> parts(chapter.blocks(), r.builtIn() ? partSize(r.id()) : partSize(r)).size()).sum();
        if (calls == 0) {
            throw ApiException.unprocessable("chapter_empty", "O capítulo ainda não tem texto para revisar.");
        }
        boolean rewrite = REWRITE.equals(request.kind());
        boolean precise = !rewrite && usage.preciseRemaining(ownerId, "review") > 0;
        UUID runId = usage.startReview(ownerId, chapter.chapterId(), calls + RETRY_CALLS, rewrite ? REWRITE : "review",
                precise);
        return new StartResult(runId, usage.remaining(ownerId), precise,
                rewrite ? 0 : usage.preciseRemaining(ownerId, "review"));
    }

    /** O que resta na semana do modelo mais preciso e as palavras do autor no capítulo (o app mostra antes). */
    public Allowance allowance(UUID ownerId, UUID bookId, UUID chapterId) {
        int own = manuscripts.chapterBrief(ownerId, bookId, chapterId)
                .orElseThrow(() -> ApiException.notFound("chapter_not_found", "Capítulo não encontrado."))
                .ownWords();
        return new Allowance(usage.preciseRemaining(ownerId, "review"), usage.preciseLimit(ownerId, "review"),
                usage.preciseRemaining(ownerId, CHAPTER), usage.preciseLimit(ownerId, CHAPTER), own,
                CHAPTER_MIN_OWN_WORDS);
    }

    /**
     * Abre a reescrita inteira: só nos planos pagos, dentro do limite da semana, com 1000 palavras escritas pelo
     * autor e o capítulo cabendo numa chamada. Gasta um uso da cota, como as outras revisões.
     */
    private StartResult startChapter(UUID ownerId, UUID bookId, ChapterText chapter) {
        if (usage.preciseLimit(ownerId, CHAPTER) <= 0) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "rewrite_chapter_plan",
                    "Reescrever o capítulo inteiro é dos planos Escritor e Autor. Veja os planos para liberar.");
        }
        int left = usage.preciseRemaining(ownerId, CHAPTER);
        if (left <= 0) {
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "rewrite_chapter_week",
                    "Você já usou as %d reescritas do capítulo inteiro dos últimos 7 dias."
                            .formatted(usage.preciseLimit(ownerId, CHAPTER)))
                    .withArgs(usage.preciseLimit(ownerId, CHAPTER));
        }
        int own = manuscripts.chapterBrief(ownerId, bookId, chapter.chapterId()).map(Manuscripts.ChapterBrief::ownWords)
                .orElse(0);
        if (own < CHAPTER_MIN_OWN_WORDS) {
            throw ApiException.unprocessable("rewrite_chapter_words",
                            ("Para reescrever o capítulo inteiro, ele precisa ter %d palavras escritas por você (texto "
                                    + "colado ou aceito da IA não conta). Agora tem %d.")
                                    .formatted(CHAPTER_MIN_OWN_WORDS, own))
                    .withArgs(CHAPTER_MIN_OWN_WORDS, own);
        }
        if (render(textBlocks(chapter)).length() > CHAPTER_MAX_CHARS) {
            throw ApiException.unprocessable("rewrite_chapter_long",
                    "Este capítulo é longo demais para reescrever de uma vez. Divida em dois ou use \"Melhorar o "
                            + "capítulo\", que vai por partes.");
        }
        UUID runId = usage.startReview(ownerId, chapter.chapterId(), 1 + RETRY_CALLS, CHAPTER, true);
        return new StartResult(runId, usage.remaining(ownerId), true, usage.preciseRemaining(ownerId, CHAPTER));
    }

    /**
     * A reescrita inteira: o capítulo todo numa chamada, com o modelo mais preciso. A resposta volta em parágrafos
     * para o app mostrar lado a lado; fica também nas notas do livro (o autor pode fechar a gaveta e voltar).
     */
    private Result rewriteChapter(UUID ownerId, Request request, BookText book, ChapterText chapter) {
        ReviewRun run = usage.useReview(ownerId, request.runId(), chapter.chapterId());
        if (!CHAPTER.equals(run.getKind())) {
            throw runInvalid();
        }
        List<Block> blocks = textBlocks(chapter);
        if (blocks.isEmpty()) {
            throw ApiException.unprocessable("chapter_empty", "O capítulo ainda não tem texto para revisar.");
        }
        String label = "o capítulo " + chapter.position()
                + (chapter.title() == null || chapter.title().isBlank() ? "" : " (\"" + chapter.title() + "\")");
        IdeaModel.Prompt prompt = Prompts.rewriteChapter(label, chapterMaterial(ownerId, request.bookId(), book),
                CHAPTER_MATERIAL, clip(request.tone(), MAX_TONE), clip(request.additions(), MAX_WISH),
                clip(request.notes(), MAX_WISH), render(blocks));
        IdeaModel model = usage.model().precise();
        IdeaModel.ChapterDraft draft = usage.run(ownerId, "review", CHAPTER, "review",
                () -> model.rewriteChapter(prompt), d -> d.paragraphs() == null ? 0 : d.paragraphs().size());
        List<String> paragraphs = draft.paragraphs() == null ? List.of() : draft.paragraphs().stream()
                .filter(p -> p != null && !p.isBlank()).map(String::strip).toList();
        if (paragraphs.isEmpty()) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "ai_bad_answer",
                    "A IA não conseguiu reescrever agora. Tente de novo.").withMessageKey("ai_bad_answer.1");
        }
        String summary = clip(draft.summary(), MAX_SUGGESTION);
        notes.saveAi(ownerId, request.bookId(), BookNotes.REVIEW, noteTitle(CHAPTER, chapter, 0, 1),
                (summary.isEmpty() ? "" : summary + "\n\n") + String.join("\n\n", paragraphs), chapter.chapterId());
        return new Result(List.of(), null, 1, 1, usage.remaining(ownerId), model.provider(), model.model(),
                model.local(), paragraphs, summary);
    }

    /** A reescrita inteira: a sinopse, os nomes e as fichas, sem o resto do livro (o custo fica previsível). */
    private List<Section> chapterMaterial(UUID ownerId, UUID bookId, BookText book) {
        List<Section> material = new ArrayList<>();
        material.add(Section.of("Sinopse do livro", manuscripts.bookContent(ownerId, bookId).synopsis()));
        material.addAll(spellingMaterial(book));
        if (book.universeId() != null) {
            Universes.Brief brief = universes.brief(book.universeId(), null);
            material.add(Section.list("Personagens (fichas)", brief.characters()));
            material.add(Section.list("Relações entre personagens", brief.relations()));
            material.add(Section.list("Lugares (fichas)", brief.places()));
        }
        return material;
    }

    private static List<Block> textBlocks(ChapterText chapter) {
        return chapter.blocks().stream().filter(b -> b.text() != null && !b.text().isBlank()).toList();
    }

    private static ApiException runInvalid() {
        return ApiException.unprocessable("review_run_invalid",
                "Esta revisão terminou ou expirou. Toque em \"Revisão com IA\" para começar outra.");
    }

    private static ChapterText chapter(BookText book, UUID chapterId) {
        return book.chapters().stream()
                .filter(c -> c.chapterId().equals(chapterId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("chapter_not_found", "Capítulo não encontrado."));
    }

    /** Ortografia: só os nomes próprios do universo, para a IA não marcar "Tomás" ou "Vel" como erro. */
    private List<Section> spellingMaterial(BookText book) {
        List<Section> material = new ArrayList<>(Prompts.typeNote(types.of(book.genre()).note()));
        if (book.universeId() != null) {
            List<String> names = new ArrayList<>(universes.vocabulary(book.universeId()));
            names.sort(String.CASE_INSENSITIVE_ORDER);
            material.add(Section.of("Nomes próprios do universo (não são erro)", String.join(", ", names)));
        }
        return material;
    }

    /**
     * Furos, continuidade e melhorias: a sinopse, as notas, as fichas e o livro inteiro (os outros capítulos, em
     * ordem, marcados como antes ou depois deste). As fichas vêm antes do texto: o corte do orçamento cai no livro.
     */
    private List<Section> storyMaterial(UUID ownerId, UUID bookId, BookText book, ChapterText chapter) {
        var content = manuscripts.bookContent(ownerId, bookId);
        List<Section> material = new ArrayList<>(Prompts.typeNote(types.of(book.genre()).note()));
        material.add(Section.of("Sinopse do livro", content.synopsis()));
        material.add(Section.list(Prompts.AUTHOR_NOTES, manuscripts.openNotes(ownerId, bookId)));
        material.add(Section.list(Prompts.OPEN_PLOTS, notes.openPlots(ownerId, bookId)));
        material.add(Section.of(Prompts.CHAPTER_PLAN, planOf(ownerId, bookId, chapter.chapterId())));
        if (book.universeId() != null) {
            // Só as fichas de quem aparece no livro: o resto só distrai a revisão
            Universes.Brief brief = universes.briefFor(book.universeId(), bookText(book));
            material.add(Section.list("Personagens (fichas)", brief.characters()));
            material.add(Section.list("Relações entre personagens", brief.relations()));
            material.add(Section.list("Lugares (fichas)", brief.places()));
            material.add(Section.list("Linha do tempo", brief.timeline()));
            material.add(Section.list("Universo \"" + brief.name() + "\"", brief.lines()));
            material.add(Section.list("Fichas do mundo", brief.lore()));
        }
        material.add(Section.of("O livro inteiro, menos o capítulo revisado (que vem depois, entre marcas)",
                otherChapters(book.chapters(), chapter, BOOK_CONTEXT)));
        return material;
    }

    /** O plano do capítulo ("o que deve acontecer"), ou null. */
    private String planOf(UUID ownerId, UUID bookId, UUID chapterId) {
        // Capítulo sem plano: o plano é null, e findFirst() não aceita elemento null (era 500 na revisão)
        return manuscripts.plans(ownerId, bookId).stream().filter(p -> chapterId.equals(p.chapterId()))
                .findFirst().map(Manuscripts.ChapterPlan::plan).orElse(null);
    }

    /** O texto do livro todo, para saber quem aparece nele. */
    static String bookText(BookText book) {
        StringBuilder out = new StringBuilder();
        for (ChapterText chapter : book.chapters()) {
            if (chapter.title() != null) {
                out.append(chapter.title()).append('\n');
            }
            for (Block block : chapter.blocks()) {
                if (block.text() != null) {
                    out.append(block.text()).append('\n');
                }
            }
        }
        return out.toString();
    }

    /**
     * Os outros capítulos do livro, em ordem, cada um com o título e se vem antes ou depois do revisado. Inteiros
     * quando cabem em {@code budget}; senão, cada um fica com a mesma parte do orçamento (o começo).
     */
    static String otherChapters(List<ChapterText> chapters, ChapterText reviewed, int budget) {
        List<String> texts = new ArrayList<>();
        for (ChapterText other : chapters) {
            if (other.chapterId().equals(reviewed.chapterId())) {
                texts.add("## Capítulo " + other.position() + " — o capítulo revisado (não repetido aqui)\n");
                continue;
            }
            String body = render(other.blocks().stream().filter(b -> b.text() != null && !b.text().isBlank()).toList());
            if (body.isBlank()) {
                continue;
            }
            String when = other.position() < reviewed.position() ? "antes" : "depois";
            String title = other.title() == null || other.title().isBlank() ? "" : " (" + other.title().strip() + ")";
            texts.add("## Capítulo " + other.position() + title + ", " + when + " do revisado\n" + body + "\n");
        }
        int total = texts.stream().mapToInt(String::length).sum();
        if (total <= budget) {
            return String.join("\n", texts);
        }
        int share = Math.max(1_000, budget / Math.max(1, texts.size()));
        StringBuilder out = new StringBuilder();
        for (String text : texts) {
            out.append(text.length() > share ? text.substring(0, share) + "…\n" : text).append('\n');
        }
        return out.toString();
    }

    /** As revisões do tipo: as que leem o livro vão numa parte grande; as outras, em partes como as frases. */
    private static int partSize(BookTypes.Review review) {
        return review.book() ? STORY_PART : STYLE_PART;
    }

    private static int partSize(String check) {
        return switch (check) {
            case "spelling" -> SPELLING_PART;
            case "style" -> STYLE_PART;
            case REWRITE -> REWRITE_PART;
            default -> STORY_PART;
        };
    }

    /** Divide os blocos com texto em partes de até {@code size} caracteres, sem quebrar parágrafo. */
    static List<List<Block>> parts(List<Block> blocks, int size) {
        List<List<Block>> parts = new ArrayList<>();
        List<Block> current = new ArrayList<>();
        int length = 0;
        for (Block block : blocks) {
            if (block.text() == null || block.text().isBlank()) {
                continue;
            }
            if (!current.isEmpty() && length + block.text().length() > size) {
                parts.add(current);
                current = new ArrayList<>();
                length = 0;
            }
            current.add(block);
            length += block.text().length() + 2;
        }
        if (!current.isEmpty()) {
            parts.add(current);
        }
        return parts;
    }

    private static int partIndex(List<List<Block>> parts, String fromBlock) {
        if (fromBlock == null || fromBlock.isBlank()) {
            return 0;
        }
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).getFirst().blockId().equals(fromBlock)) {
                return i;
            }
        }
        throw ApiException.unprocessable("review_part_invalid",
                "O capítulo mudou durante a revisão. Comece de novo.");
    }

    /**
     * "Melhorar o capítulo", uma parte: os parágrafos vão numerados e voltam só os que a IA melhorou, cada um
     * inteiro no lugar do original ("Aceitar" no app troca só as palavras que mudaram).
     */
    private Result rewrite(UUID ownerId, Request request, BookText book, ChapterText chapter, List<List<Block>> parts,
                           int index, String label) {
        List<Block> part = parts.get(index);
        String wish = request.request() == null ? "" : clip(request.request(), MAX_REQUEST);
        IdeaModel.Prompt prompt = Prompts.rewrite(label, spellingMaterial(book), SPELLING_MATERIAL, wish,
                numbered(part));
        IdeaModel model = usage.model();
        List<Item> items = usage.run(ownerId, "review", REWRITE, "review",
                () -> rewritten(model.rewrite(prompt), part), List::size);
        String next = index + 1 < parts.size() ? parts.get(index + 1).getFirst().blockId() : null;
        if (!items.isEmpty()) {
            notes.saveAi(ownerId, request.bookId(), BookNotes.REVIEW, noteTitle(REWRITE, chapter, index, parts.size()),
                    noteBody(items), chapter.chapterId());
        }
        return new Result(items, next, index + 1, parts.size(), usage.remaining(ownerId), model.provider(),
                model.model(), model.local());
    }

    /** "[1] Primeiro parágrafo\n\n[2] Segundo…": o número é como a IA diz qual parágrafo reescreveu. */
    static String numbered(List<Block> part) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < part.size(); i++) {
            if (i > 0) {
                out.append("\n\n");
            }
            out.append('[').append(i + 1).append("] ").append(part.get(i).text());
        }
        return out.toString();
    }

    /**
     * Cada parágrafo reescrito vira um apontamento que substitui o parágrafo inteiro, na ordem do texto. Caem o
     * número que não existe, o repetido, o igual ao original e o que cresceu demais (a IA inventando).
     */
    static List<Item> rewritten(List<IdeaModel.Rewritten> answer, List<Block> part) {
        java.util.TreeMap<Integer, Item> byParagraph = new java.util.TreeMap<>();
        if (answer == null) {
            return List.of();
        }
        for (IdeaModel.Rewritten paragraph : answer) {
            if (paragraph == null || paragraph.paragraph() < 1 || paragraph.paragraph() > part.size()
                    || byParagraph.containsKey(paragraph.paragraph())) {
                continue;
            }
            Block block = part.get(paragraph.paragraph() - 1);
            String text = paragraph.text() == null ? "" : paragraph.text().strip();
            if (text.isEmpty() || text.equals(block.text().strip()) || text.length() > grown(block.text())) {
                continue;
            }
            byParagraph.put(paragraph.paragraph(),
                    new Item(block.blockId(), block.text(), clip(paragraph.why(), MAX_PROBLEM), text, true));
        }
        return List.copyOf(byParagraph.values());
    }

    /** Até onde a reescrita pode crescer: melhorar a escrita não dobra o parágrafo. */
    private static int grown(String original) {
        return original.length() * 2 + 200;
    }

    private static String render(List<Block> part) {
        return String.join("\n\n", part.stream().map(Block::text).toList());
    }

    /**
     * Confere cada apontamento contra o trecho revisado: acha o bloco do trecho citado (exato, ou sem diferença de
     * maiúsculas) e usa o texto como está no capítulo. Na ortografia e nas frases, sem trecho achado ou sem
     * sugestão diferente, o apontamento cai (a sugestão substitui o trecho); nos outros, fica sem trecho.
     * Repetidos caem.
     */
    static List<Item> locate(List<Finding> findings, List<Block> part, String check) {
        return locate(findings, part, check, null);
    }

    /**
     * Com {@code proofText} (o pedido inteiro: material e capítulo), a revisão precisa de prova: o trecho citado
     * precisa estar no capítulo e a prova ({@code evidence}), quando veio, precisa existir no material, sem
     * diferença de espaços, aspas, maiúsculas ou acentos. Sem isso, o apontamento cai. A prova entra no problema,
     * para o autor ver de onde veio. Dois apontamentos no mesmo trecho: fica o primeiro.
     */
    static List<Item> locate(List<Finding> findings, List<Block> part, String check, String proofText) {
        if (proofText == null) {
            return locateOnly(findings, part, check);
        }
        String haystack = loose(proofText);
        List<Item> items = new ArrayList<>();
        Set<String> quotes = new HashSet<>();
        for (Item item : locateOnly(proved(findings, haystack), part, check)) {
            if (item.quote() == null || !quotes.add(loose(item.quote()))) {
                continue;
            }
            items.add(item);
        }
        return items;
    }

    /** Os apontamentos cuja prova, quando veio, existe no pedido; a prova vai junto no texto do problema. */
    private static List<Finding> proved(List<Finding> findings, String haystack) {
        List<Finding> kept = new ArrayList<>();
        if (findings == null) {
            return kept;
        }
        boolean en = com.booksmith.common.i18n.AppLocale.EN.equals(com.booksmith.common.i18n.AppLocale.current());
        for (Finding finding : findings) {
            if (finding == null) {
                continue;
            }
            String evidence = clip(finding.evidence(), MAX_EVIDENCE);
            if (evidence.isEmpty()) {
                kept.add(finding);
                continue;
            }
            String probe = loose(evidence.endsWith("…") ? evidence.substring(0, evidence.length() - 1) : evidence);
            if (probe.length() < 8 || !haystack.contains(probe)) {
                continue;
            }
            String problem = finding.problem() == null ? "" : finding.problem().strip();
            kept.add(new Finding(finding.quote(), evidence,
                    problem + (en ? "\nIn the book: “" : "\nNo livro: “") + evidence + "”", finding.suggestion()));
        }
        return kept;
    }

    /** Para comparar a prova com o pedido: sem acento, minúsculas, espaços e aspas iguais. */
    static String loose(String text) {
        return plain(text).replaceAll("[“”«»\"]", "\"").replaceAll("[‘’]", "'").replaceAll("\\s+", " ").strip();
    }

    private static List<Item> locateOnly(List<Finding> findings, List<Block> part, String check) {
        boolean spelling = "spelling".equals(check);
        boolean replaces = spelling || "style".equals(check);
        List<Item> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (findings == null) {
            return items;
        }
        for (Finding finding : findings) {
            if (finding == null || items.size() >= MAX_FINDINGS) {
                continue;
            }
            String problem = clip(finding.problem(), MAX_PROBLEM);
            String suggestion = clip(finding.suggestion(), MAX_SUGGESTION);
            String quote = clip(finding.quote(), MAX_QUOTE);
            Item placed = place(quote, part);
            if (replaces) {
                if (placed == null) {
                    continue;
                }
                suggestion = spelling ? fullCorrection(placed.quote(), suggestion) : suggestion.strip();
                if (suggestion.isEmpty() || suggestion.equals(placed.quote())) {
                    continue;
                }
            }
            if (problem.isEmpty() && suggestion.isEmpty()) {
                continue;
            }
            String foundQuote = placed == null ? null : placed.quote();
            if (!seen.add(foundQuote + "|" + problem)) {
                continue;
            }
            items.add(new Item(placed == null ? null : placed.blockId(), foundQuote, problem, suggestion, replaces));
        }
        return items;
    }

    /**
     * A correção precisa substituir o trecho inteiro ("Corrigir" troca quote por ela). Modelos pequenos às vezes
     * devolvem só a palavra corrigida ("nao respondeu" → "não"): aí a palavra entra no lugar da mais parecida do
     * trecho ("não respondeu"). Outras vezes devolvem a frase inteira para um trecho curto ("bolço" → "Ela não
     * respondeu. Guardou a carta no bolso."): aí vale só o pedaço da frase que corresponde ao trecho ("bolso"),
     * senão o texto sairia duplicado. Sem correspondência parecida, a correção é descartada (vazio).
     */
    static String fullCorrection(String quote, String suggestion) {
        String[] quoteWords = quote.split("\\s+");
        String[] fixWords = suggestion.split("\\s+");
        if (suggestion.isBlank() || fixWords.length == quoteWords.length) {
            return suggestion;
        }
        if (fixWords.length > quoteWords.length) {
            return matchingPiece(quote, quoteWords.length, fixWords);
        }
        if (fixWords.length != 1) {
            return "";
        }
        String fix = fixWords[0];
        int best = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < quoteWords.length; i++) {
            int distance = distance(plain(core(quoteWords[i])), plain(core(fix)));
            if (distance < bestDistance) {
                best = i;
                bestDistance = distance;
            }
        }
        String word = core(quoteWords[best]);
        if (bestDistance > Math.max(2, word.length() / 2)) {
            return "";
        }
        quoteWords[best] = quoteWords[best].replace(word, core(fix));
        return String.join(" ", quoteWords);
    }

    /**
     * O pedaço da correção longa, com o mesmo número de palavras do trecho, mais parecido com ele. A pontuação das
     * pontas só fica se o trecho também a tinha ("respondeu." não entra no lugar de "respondeu").
     */
    private static String matchingPiece(String quote, int size, String[] fixWords) {
        String target = plain(quote);
        String best = "";
        int bestDistance = Integer.MAX_VALUE;
        for (int start = 0; start + size <= fixWords.length; start++) {
            String piece = trimLike(quote, String.join(" ", Arrays.copyOfRange(fixWords, start, start + size)));
            int distance = distance(target, plain(piece));
            if (distance < bestDistance) {
                best = piece;
                bestDistance = distance;
            }
        }
        return bestDistance <= Math.max(2, quote.length() / 3) ? best : "";
    }

    /** Tira a pontuação das pontas do pedaço quando o trecho original não a tem ali. */
    private static String trimLike(String quote, String piece) {
        String result = piece;
        if (!quote.isEmpty() && !isMark(quote.charAt(quote.length() - 1))) {
            result = result.replaceAll("[\\p{Punct}«»“”…]+$", "");
        }
        if (!quote.isEmpty() && !isMark(quote.charAt(0))) {
            result = result.replaceAll("^[\\p{Punct}«»“”…]+", "");
        }
        return result;
    }

    private static boolean isMark(char c) {
        return !Character.isLetterOrDigit(c) && !Character.isWhitespace(c);
    }

    /** A palavra sem a pontuação em volta ("bolço." → "bolço"). */
    private static String core(String word) {
        return word.replaceAll("^[\\p{Punct}«»“”…]+|[\\p{Punct}«»“”…]+$", "");
    }

    /** Sem acento e em minúsculas, para comparar "nao" com "não". */
    private static String plain(String word) {
        return java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    /** Distância de edição (Levenshtein) entre duas palavras curtas. */
    static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    /** O bloco onde o trecho está e o trecho como está escrito lá; null se não achou. */
    private static Item place(String quote, List<Block> part) {
        if (quote.isEmpty()) {
            return null;
        }
        for (Block block : part) {
            if (block.text().contains(quote)) {
                return new Item(block.blockId(), quote, null, null, false);
            }
        }
        String lower = quote.toLowerCase(Locale.ROOT);
        for (Block block : part) {
            int at = block.text().toLowerCase(Locale.ROOT).indexOf(lower);
            if (at >= 0) {
                return new Item(block.blockId(), block.text().substring(at, at + quote.length()), null, null, false);
            }
        }
        return null;
    }

    private static String clip(String text, int max) {
        String value = text == null ? "" : text.strip();
        return value.length() > max ? value.substring(0, max - 1) + "…" : value;
    }

    private static ApiException invalid(String message) {
        return ApiException.unprocessable("review_invalid", message);
    }
}
