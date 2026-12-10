package com.booksmith.assist.internal.illustration;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.universe.api.CharacterAge;
import com.booksmith.universe.api.Universes;
import com.booksmith.universe.api.Universes.KnownEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Ilustrações com IA (Estúdio Visual, §4.8): o retrato de um personagem (a partir da aparência da ficha), a cena de
 * um capítulo (com o lugar do universo e os retratos dos personagens como referência) e a arte da capa de um livro
 * (sem letras: o título entra no editor de capa; com o tema em branco, sai da sinopse, de quem e de onde). A imagem vai para a biblioteca do universo, marcada
 * como IA. Limite por pessoa em 7 dias; só as que deram certo contam (o fornecedor não cobra as recusadas pelo
 * filtro nem as que falham). O pedido ao gerador é montado em {@link IllustrationPrompt}, só com dados
 * estruturados: nenhum modelo de texto participa, então não há custo de tokens.
 */
@Slf4j
@Service
public class IllustrationService {

    static final String PORTRAIT = "portrait";
    static final String SCENE = "scene";
    static final String COVER = "cover";
    /** Folha de referência do personagem (novela em vídeo). */
    static final String SHEET = "sheet";
    /** Quadro do storyboard da novela: a cena em pé (9:16), com as folhas aprovadas como referência. */
    static final String FRAME = "frame";
    /** Folha de um cenário ou de um objeto da novela ({@code format} = {@code location} ou {@code prop}). */
    static final String WORLD = "world";
    /** Campos do corpo: na folha de referência, só as opções da lista (o texto livre fica de fora). */
    static final Duration WINDOW = Duration.ofDays(7);
    static final Duration QUEUE_WAIT = Duration.ofMinutes(2);

    private final ImageModel model;
    private final IllustrationProperties properties;
    private final ImageGenerationRepository generations;
    private final Universes universes;
    private final Manuscripts manuscripts;
    private final Clock clock;
    /** O plano de cada conta (null nos testes: vale o limite do servidor). */
    private final Entitlements entitlements;
    private final Semaphore gate;
    /** O custo de cada imagem no livro-caixa (null nos testes). */
    private com.booksmith.common.costs.CostLedger ledger;

    @Autowired(required = false)
    void setLedger(com.booksmith.common.costs.CostLedger ledger) {
        this.ledger = ledger;
    }

    IllustrationService(ImageModel model, IllustrationProperties properties, ImageGenerationRepository generations,
                        Universes universes, Manuscripts manuscripts, Clock clock) {
        this(model, properties, generations, universes, manuscripts, clock, null);
    }

    @Autowired
    IllustrationService(ImageModel model, IllustrationProperties properties, ImageGenerationRepository generations,
                        Universes universes, Manuscripts manuscripts, Clock clock, Entitlements entitlements) {
        this.entitlements = entitlements;
        this.model = model;
        this.properties = properties;
        this.generations = generations;
        this.universes = universes;
        this.manuscripts = manuscripts;
        this.clock = clock;
        this.gate = new Semaphore(Math.max(1, properties.concurrency()), true);
    }

    /**
     * @param kind          {@code portrait} (de {@code characterId}), {@code scene} (com {@code characterIds} e
     *                      {@code placeId}) ou {@code cover} (de {@code bookId}, com {@code placeId} opcional)
     * @param format        cena: {@code page}, {@code opening} ou {@code vignette}
     * @param framing       retrato: {@code face}, {@code half} ou {@code full}
     * @param timeOfDay     cena: {@code dawn}, {@code day}, {@code dusk}, {@code night}, {@code storm}, {@code indoor}
     * @param mood          cena e capa: {@code calm}, {@code tense}, {@code joyful}, {@code melancholic},
     *                      {@code mysterious}, {@code epic}, {@code romantic}, {@code eerie}
     * @param shot          cena: {@code wide}, {@code medium}, {@code close}, {@code low}, {@code high}
     * @param subject       capa: o que ela mostra
     * @param setAsPortrait retrato: a imagem vira o retrato do personagem
     * @param format        também no quadro da novela: {@code portraits} (o retrato de cada personagem como referência)
     *                      ou {@code sheets} (as folhas de {@code referenceImageIds})
     * @param editImageId   a imagem atual (da galeria do universo), ajustada conforme {@code change} em vez de gerar
     *                      do zero: vai como primeira referência e só muda o que foi pedido
     * @param change        o que mudar na imagem atual (até 300 caracteres); sem {@code editImageId}, é ignorado
     */
    public record Request(String kind, UUID universeId, UUID characterId, List<UUID> characterIds, String scene,
                          String format, String framing, String expression, String art, Boolean color, String palette,
                          String detail, String background, String extra, Boolean setAsPortrait, UUID placeId,
                          String timeOfDay, String mood, String shot, UUID bookId, String subject,
                          List<UUID> referenceImageIds, UUID editImageId, String change, List<WorldRef> world,
                          boolean strict) {

        /** O pedido do app (sem {@code strict}: o rigor vem da idade de quem aparece; o máximo é decisão do servidor). */
        @JsonCreator
        public Request(String kind, UUID universeId, UUID characterId, List<UUID> characterIds, String scene,
                       String format, String framing, String expression, String art, Boolean color, String palette,
                       String detail, String background, String extra, Boolean setAsPortrait, UUID placeId,
                       String timeOfDay, String mood, String shot, UUID bookId, String subject,
                       List<UUID> referenceImageIds, UUID editImageId, String change, List<WorldRef> world) {
            this(kind, universeId, characterId, characterIds, scene, format, framing, expression, art, color, palette,
                    detail, background, extra, setAsPortrait, placeId, timeOfDay, mood, shot, bookId, subject,
                    referenceImageIds, editImageId, change, world, false);
        }

        /** O mesmo pedido no rigor máximo (novela infantil). */
        public Request strictly() {
            return new Request(kind, universeId, characterId, characterIds, scene, format, framing, expression, art,
                    color, palette, detail, background, extra, setAsPortrait, placeId, timeOfDay, mood, shot, bookId,
                    subject, referenceImageIds, editImageId, change, world, true);
        }

        public Request(String kind, UUID universeId, UUID characterId, List<UUID> characterIds, String scene,
                       String format, String framing, String expression, String art, Boolean color, String palette,
                       String detail, String background, String extra, Boolean setAsPortrait, UUID placeId,
                       String timeOfDay, String mood, String shot, UUID bookId, String subject,
                       List<UUID> referenceImageIds, UUID editImageId, String change) {
            this(kind, universeId, characterId, characterIds, scene, format, framing, expression, art, color, palette,
                    detail, background, extra, setAsPortrait, placeId, timeOfDay, mood, shot, bookId, subject,
                    referenceImageIds, editImageId, change, null);
        }

        public Request(String kind, UUID universeId, UUID characterId, List<UUID> characterIds, String scene,
                       String format, String framing, String expression, String art, Boolean color, String palette,
                       String detail, String background, String extra, Boolean setAsPortrait, UUID placeId,
                       String timeOfDay, String mood, String shot, UUID bookId, String subject,
                       List<UUID> referenceImageIds) {
            this(kind, universeId, characterId, characterIds, scene, format, framing, expression, art, color, palette,
                    detail, background, extra, setAsPortrait, placeId, timeOfDay, mood, shot, bookId, subject,
                    referenceImageIds, null, null);
        }
    }

    /** No quadro da novela: a folha aprovada de um cenário ou objeto que aparece na cena. */
    public record WorldRef(UUID imageId, String kind, String name) {
    }

    /** {@code nextAt}: quando volta a haver vaga, se o limite acabou. */
    public record Status(boolean enabled, int weeklyLimit, int remaining, Instant nextAt) {

        int limit() {
            return weeklyLimit;
        }
    }

    public record Result(UUID imageId, String url, String caption, boolean portrait, int remaining) {
    }

    public Status status(UUID ownerId) {
        Instant weekAgo = Instant.now(clock).minus(WINDOW);
        List<ImageGeneration> counted = generations.findAllByUserIdAndStatusAndCreatedAtAfterOrderByCreatedAtAsc(
                ownerId, ImageGeneration.READY, weekAgo);
        int limit = weeklyLimit(ownerId);
        int remaining = Math.max(0, limit - counted.size());
        Instant oldest = counted.isEmpty() ? null : counted.getFirst().getCreatedAt();
        Instant nextAt = remaining > 0 || counted.isEmpty() ? null
                : (oldest == null ? Instant.now(clock) : oldest).plus(WINDOW);
        return new Status(enabled(ownerId), limit, remaining, nextAt);
    }

    /** Ilustrações por semana, pelo plano da conta; o {@code weekly-limit} do servidor é só o teto. */
    int weeklyLimit(UUID ownerId) {
        if (properties.unlimitedUsers().contains(ownerId)) {
            return com.booksmith.assist.internal.AiProperties.UNLIMITED;
        }
        return entitlements == null ? properties.weeklyLimit()
                : Math.min(entitlements.limits(ownerId).illustrationsPerWeek(), properties.weeklyLimit());
    }

    /**
     * @throws ApiException 503 {@code illustrations_disabled}; 429 {@code illustration_weekly_limit};
     *                      422 {@code illustration_invalid}, {@code book_not_complete} ou {@code illustration_moderated};
     *                      502/504 se o gerador falhar
     */
    public Result generate(UUID ownerId, Request request) {
        if (!enabled(ownerId)) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "illustrations_disabled",
                    "As ilustrações com IA estão desligadas neste servidor.");
        }
        if (request == null || request.kind() == null) {
            throw ApiException.unprocessable("illustration_invalid", "Escolha retrato, cena ou capa.").withMessageKey("illustration_invalid.6");
        }
        Manuscripts.BookBrief book = COVER.equals(request.kind()) ? book(ownerId, request.bookId()) : null;
        UUID universeId = book != null ? book.universeId() : request.universeId();
        if (universeId == null) {
            throw ApiException.unprocessable("illustration_invalid", "Escolha o universo da ilustração.").withMessageKey("illustration_invalid.5");
        }
        universes.requireOwned(ownerId, universeId);
        Map<UUID, KnownEntity> characters = universes.entities(universeId).stream()
                .filter(e -> "character".equals(e.kind()))
                .collect(Collectors.toMap(KnownEntity::id, Function.identity()));
        IllustrationPrompt.Style style = new IllustrationPrompt.Style(request.art(), !Boolean.FALSE.equals(request.color()),
                request.palette(), request.detail(), request.background());
        Plan plan = switch (request.kind()) {
            case PORTRAIT -> portraitPlan(request, universeId, style, characters);
            case SCENE -> scenePlan(request, universeId, style, characters);
            case COVER -> coverPlan(request, book, style, characters);
            case SHEET -> sheetPlan(request, universeId, style, characters);
            case FRAME -> framePlan(request, universeId, style, characters);
            case WORLD -> worldPlan(request, universeId, style);
            default -> throw ApiException.unprocessable("illustration_invalid", "Escolha retrato, cena ou capa.").withMessageKey("illustration_invalid.6");
        };
        if (!FRAME.equals(request.kind())) {
            plan = adjusted(plan, request, universeId);
        }
        if (request.strict()) {
            // Novela infantil: o filtro do gerador no mais rígido com qualquer elenco, e o pedido diz o público
            plan = new Plan(plan.kind(), plan.prompt() + " " + IllustrationPrompt.KIDS, plan.width(), plan.height(),
                    plan.references(), plan.entityIds(), plan.caption(), plan.portraitFor(), true);
        }
        // O formulário é conferido antes da cota: um pedido inválido diz o que está errado, não "limite da semana"
        Status status = status(ownerId);
        if (status.limit() == 0) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "plan_feature",
                    "As ilustrações com IA fazem parte dos planos pagos. Veja os planos para liberar.", Map.of());
        }
        if (status.remaining() <= 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "illustration_weekly_limit",
                    "Você já criou as %d ilustrações com IA desta semana. A próxima vaga abre em 7 dias contados da mais antiga."
                            .formatted(status.limit()),
                    status.nextAt() == null ? Map.of() : Map.of("nextAt", status.nextAt().toString())).withArgs(status.limit());
        }
        return run(ownerId, universeId, plan);
    }

    private Manuscripts.BookBrief book(UUID ownerId, UUID bookId) {
        if (bookId == null) {
            throw ApiException.unprocessable("illustration_invalid", "Escolha o livro da capa.").withMessageKey("illustration_invalid.2");
        }
        Manuscripts.BookBrief book = manuscripts.bookBrief(ownerId, bookId)
                .orElseThrow(() -> ApiException.notFound("book_not_found", "Livro não encontrado."));
        if (!book.written()) {
            throw ApiException.unprocessable("cover_needs_chapter",
                    "A capa com IA abre quando o livro tiver um capítulo escrito (%d palavras ou mais) ou marcado como concluído."
                            .formatted(Manuscripts.COVER_MIN_WORDS)).withArgs(Manuscripts.COVER_MIN_WORDS);
        }
        if (book.universeId() == null) {
            throw ApiException.unprocessable("illustration_invalid", "O livro precisa de um universo para guardar a capa.").withMessageKey("illustration_invalid.8");
        }
        return book;
    }

    private Plan portraitPlan(Request request, UUID universeId, IllustrationPrompt.Style style,
                              Map<UUID, KnownEntity> characters) {
        KnownEntity character = request.characterId() == null ? null : characters.get(request.characterId());
        if (character == null) {
            throw ApiException.unprocessable("illustration_invalid", "Escolha o personagem do retrato.").withMessageKey("illustration_invalid.4");
        }
        Integer variant = faceVariant(request.format());
        if (variant != null) {
            // Opção de rosto do elenco: sem o retrato atual como referência, senão as quatro saem iguais a ele
            int[] size = IllustrationPrompt.PORTRAIT_SIZE;
            return new Plan(PORTRAIT, IllustrationPrompt.face(style, person(character), variant), size[0], size[1],
                    List.of(), List.of(character.id()),
                    "Rosto de " + character.name() + ", opção " + (variant + 1) + " (IA)", null, isMinor(character));
        }
        // O retrato atual entra como referência (o novo continua parecido com ele) e, por último, a imagem de exemplo
        // que o autor escolheu (opcional, da galeria do universo), como na folha
        List<String> references = new ArrayList<>(universes.portraitReference(universeId, character.id()).stream().toList());
        boolean example = false;
        for (UUID imageId : exampleIds(request)) {
            example = universes.imageReference(universeId, imageId).map(references::add).orElse(false);
        }
        String prompt = IllustrationPrompt.portrait(style, person(character), request.framing(), request.expression(),
                request.extra(), example);
        UUID portraitFor = Boolean.TRUE.equals(request.setAsPortrait()) ? character.id() : null;
        int[] size = IllustrationPrompt.PORTRAIT_SIZE;
        return new Plan(PORTRAIT, prompt, size[0], size[1], references, List.of(character.id()),
                "Retrato de " + character.name() + " (IA)", portraitFor, isMinor(character));
    }

    /** {@code face-0} a {@code face-3}: a opção de rosto do elenco da novela; qualquer outro formato → null. */
    static Integer faceVariant(String format) {
        if (format == null || !format.startsWith(FACE_FORMAT)) {
            return null;
        }
        try {
            int variant = Integer.parseInt(format.substring(FACE_FORMAT.length()));
            return variant >= 0 && variant < IllustrationPrompt.FACE_OPTIONS ? variant : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** O formato do pedido de rosto do elenco, seguido do número da opção. */
    static final String FACE_FORMAT = "face-";

    /** A imagem de exemplo do autor: só uma (a primeira), para não diluir a referência do retrato atual. */
    private static List<UUID> exampleIds(Request request) {
        return request.referenceImageIds() == null ? List.of() : request.referenceImageIds().stream().limit(1).toList();
    }

    private Plan sheetPlan(Request request, UUID universeId, IllustrationPrompt.Style style,
                           Map<UUID, KnownEntity> characters) {
        KnownEntity character = request.characterId() == null ? null : characters.get(request.characterId());
        if (character == null) {
            throw ApiException.unprocessable("illustration_invalid", "Escolha o personagem da folha de referência.").withMessageKey("illustration_invalid.3");
        }
        // O exemplo do autor (opcional) vai por último: o texto do pedido diz que é a última referência
        List<String> references = new ArrayList<>(universes.portraitReference(universeId, character.id()).stream().toList());
        boolean example = false;
        for (UUID imageId : exampleIds(request)) {
            example = universes.imageReference(universeId, imageId).map(references::add).orElse(false);
        }
        String prompt = IllustrationPrompt.sheet(style, person(character), example);
        int[] size = IllustrationPrompt.SHEET_SIZE;
        return new Plan(SHEET, prompt, size[0], size[1], references, List.of(character.id()),
                "Folha de referência de " + character.name() + " (IA)", null, isMinor(character));
    }

    /**
     * O quadro de uma cena da novela: em pé, como um fotograma, com as folhas de referência aprovadas (no lugar dos
     * retratos) para o rosto e a roupa saírem iguais em todas as cenas.
     */
    private Plan framePlan(Request request, UUID universeId, IllustrationPrompt.Style style,
                           Map<UUID, KnownEntity> characters) {
        Cast cast = cast(request.characterIds(), universeId, characters);
        List<String> sheets = new ArrayList<>();
        for (UUID imageId : request.referenceImageIds() == null ? List.<UUID>of() : request.referenceImageIds()) {
            universes.imageReference(universeId, imageId).ifPresent(sheets::add);
        }
        // Retratos quando pedidos (e existirem); senão as folhas; sem folhas, os retratos
        boolean portraits = ("portraits".equals(request.format()) && !cast.references().isEmpty()) || sheets.isEmpty();
        List<String> references = new ArrayList<>(portraits ? cast.references() : sheets);
        List<String> names = cast.people().stream().map(IllustrationPrompt.Person::name).toList();
        // De quem é cada referência: os retratos seguem quem tem retrato; as folhas vêm na ordem da cena (só dá para
        // afirmar quando há uma folha por pessoa)
        List<String> refNames = portraits ? cast.portraitNames()
                : sheets.size() == names.size() ? names : null;
        String look = portraits ? "faces and bodies exactly as in the character portraits"
                : "characters exactly as in the reference sheets";
        String change = change(request, cast.minors() || request.strict());
        String prompt;
        if (request.editImageId() != null && !change.isEmpty()) {
            String previous = universes.imageReference(universeId, request.editImageId())
                    .orElseThrow(() -> ApiException.unprocessable("novela_frame_missing",
                            "O quadro anterior não está mais na galeria. Gere do zero.").withMessageKey("novela_frame_missing.3"));
            references.addFirst(previous);
            prompt = IllustrationPrompt.frameEdit(style, request.scene(), change, cast.people(), look);
            prompt = prompt + " " + IllustrationPrompt.whoIsWho(names, refNames, 2) + ".";
        } else {
            prompt = IllustrationPrompt.scene(style, request.scene(), null, cast.people(), null, null, null,
                    "vertical cinematic film still, " + look);
            prompt = prompt + " " + IllustrationPrompt.whoIsWho(names, refNames, 1) + ".";
        }
        // Os cenários e objetos da cena vão depois das pessoas, até o limite de referências do gerador
        List<String> kinds = new ArrayList<>();
        List<String> worldNames = new ArrayList<>();
        int firstWorld = references.size() + 1;
        for (WorldRef item : request.world() == null ? List.<WorldRef>of() : request.world()) {
            if (references.size() >= FluxClient.MAX_REFERENCES) {
                break;
            }
            universes.imageReference(universeId, item.imageId()).ifPresent(ref -> {
                references.add(ref);
                kinds.add(item.kind());
                worldNames.add(item.name());
            });
        }
        if (!worldNames.isEmpty()) {
            prompt = prompt + " " + IllustrationPrompt.worldRefs(kinds, worldNames, firstWorld) + ".";
        }
        int[] size = IllustrationPrompt.FRAME_SIZE;
        return new Plan(FRAME, prompt, size[0], size[1], references, cast.ids(), "Quadro da novela (IA)", null,
                cast.minors());
    }

    /** A folha de um cenário ou objeto da novela: o nome em {@code subject} e a descrição em {@code scene}. */
    private Plan worldPlan(Request request, UUID universeId, IllustrationPrompt.Style style) {
        String kind = "prop".equals(request.format()) ? "prop" : "location";
        List<String> references = new ArrayList<>();
        boolean example = false;
        for (UUID imageId : exampleIds(request)) {
            example = universes.imageReference(universeId, imageId).map(references::add).orElse(false);
        }
        String prompt = IllustrationPrompt.world(style, kind, request.subject(), request.scene(), example);
        int[] size = IllustrationPrompt.SHEET_SIZE;
        String name = request.subject() == null ? "" : request.subject().strip();
        return new Plan(WORLD, prompt, size[0], size[1], references,
                request.placeId() == null ? List.of() : List.of(request.placeId()),
                ("prop".equals(kind) ? "Objeto: " : "Cenário: ") + name + " (IA)", null, false);
    }

    private Plan scenePlan(Request request, UUID universeId, IllustrationPrompt.Style style,
                           Map<UUID, KnownEntity> characters) {
        Cast cast = cast(request.characterIds(), universeId, characters);
        IllustrationPrompt.Place place = place(universeId, request.placeId());
        int[] size = IllustrationPrompt.size(request.format());
        String prompt = IllustrationPrompt.scene(style, request.scene(), place, cast.people(), request.timeOfDay(),
                request.mood(), request.shot(), request.extra());
        String scene = request.scene().strip();
        String caption = (scene.length() > 120 ? scene.substring(0, 119) + "…" : scene) + " (IA)";
        List<UUID> entityIds = new ArrayList<>(cast.ids());
        if (request.placeId() != null) {
            entityIds.add(request.placeId());
        }
        return new Plan(SCENE, prompt, size[0], size[1], cast.references(), entityIds, caption, null, cast.minors());
    }

    private Plan coverPlan(Request request, Manuscripts.BookBrief book, IllustrationPrompt.Style style,
                           Map<UUID, KnownEntity> characters) {
        Cast cast = cast(request.characterIds(), book.universeId(), characters);
        IllustrationPrompt.Place place = place(book.universeId(), request.placeId());
        // A sinopse entra só com o tema em branco, e só se não tiver as palavras barradas (nudez, sensualidade…)
        String story = book.synopsis() == null || TraitCheck.blocked(book.synopsis()) ? null : book.synopsis();
        String prompt = IllustrationPrompt.cover(style, book.title(), book.fanfic(), request.subject(), story, place,
                cast.people(), request.mood(), request.extra());
        int[] size = IllustrationPrompt.COVER_SIZE;
        List<UUID> entityIds = new ArrayList<>(cast.ids());
        if (place != null) {
            entityIds.add(request.placeId());
        }
        return new Plan(COVER, prompt, size[0], size[1], cast.references(), entityIds,
                "Arte da capa de " + book.title() + " (IA)", null, cast.minors());
    }

    /** O lugar do universo escolhido (ou null); de outro universo ou apagado → 422. */
    private IllustrationPrompt.Place place(UUID universeId, UUID placeId) {
        return placeId == null ? null
                : universes.placeBrief(universeId, placeId)
                        .map(p -> new IllustrationPrompt.Place(p.name(), p.type(), p.description()))
                        .orElseThrow(() -> ApiException.unprocessable("illustration_invalid", "Lugar não encontrado neste universo.").withMessageKey("illustration_invalid.7"));
    }

    /** Os personagens escolhidos (até 4): descrição da ficha e o retrato de quem tem, como referência. */
    private Cast cast(List<UUID> requested, UUID universeId, Map<UUID, KnownEntity> characters) {
        List<UUID> ids = requested == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(requested));
        if (ids.size() > IllustrationPrompt.MAX_CHARACTERS) {
            throw ApiException.unprocessable("illustration_invalid",
                    "Escolha até %d personagens.".formatted(IllustrationPrompt.MAX_CHARACTERS)).withMessageKey("illustration_invalid.1").withArgs(IllustrationPrompt.MAX_CHARACTERS);
        }
        List<IllustrationPrompt.Person> people = new ArrayList<>();
        List<String> references = new ArrayList<>();
        List<String> portraitNames = new ArrayList<>();
        for (UUID id : ids) {
            KnownEntity character = characters.get(id);
            if (character == null) {
                throw ApiException.unprocessable("illustration_invalid", "Personagem não encontrado neste universo.").withMessageKey("illustration_invalid.11");
            }
            people.add(person(character));
            universes.portraitReference(universeId, id).ifPresent(ref -> {
                references.add(ref);
                portraitNames.add(character.name());
            });
        }
        boolean minors = ids.stream().map(characters::get).anyMatch(IllustrationService::isMinor);
        return new Cast(ids, people, references, portraitNames, minors);
    }

    private Result run(UUID ownerId, UUID universeId, Plan plan) {
        boolean acquired;
        try {
            acquired = gate.tryAcquire(QUEUE_WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy().causedBy(e);
        }
        if (!acquired) {
            throw busy();
        }
        long started = System.nanoTime();
        ImageModel.Generated generated;
        try {
            generated = model.generate(plan.prompt(), plan.width(), plan.height(), plan.references(), plan.minors());
        } catch (ApiException e) {
            String status = "illustration_moderated".equals(e.getCode()) ? ImageGeneration.MODERATED : ImageGeneration.FAILED;
            record(ownerId, universeId, plan.kind(), status, null, null, started);
            throw e;
        } finally {
            gate.release();
        }
        Universes.GeneratedImage image = universes.addGeneratedImage(ownerId, universeId, generated.bytes(),
                generated.contentType(), plan.caption(), plan.entityIds(), plan.portraitFor());
        record(ownerId, universeId, plan.kind(), ImageGeneration.READY, generated.costCredits(), image.id(), started);
        return new Result(image.id(), image.url(), image.caption(), plan.portraitFor() != null,
                status(ownerId).remaining());
    }

    private void record(UUID ownerId, UUID universeId, String kind, String status, Double cost, UUID imageId,
                        long started) {
        int durationMs = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        generations.save(ImageGeneration.builder()
                .userId(ownerId).universeId(universeId).kind(kind)
                .provider(model.provider()).model(model.model()).status(status)
                .costCredits(cost == null ? null : BigDecimal.valueOf(cost)).imageId(imageId).durationMs(durationMs)
                .build());
        log.info("Ilustração {} {} em {} ms ({}, {} créditos) para userId: {}", kind, status, durationMs, model.model(),
                cost, ownerId);
        // 1 crédito da BFL = US$ 0,01
        if (ledger != null && cost != null && cost > 0) {
            ledger.record("bfl", model.model(), kind, ownerId, cost, "credits", cost * 0.01, false);
        }
    }

    /** Ligada no servidor e, enquanto o {@code only-users} estiver preenchido, só para essas contas. */
    private boolean enabled(UUID ownerId) {
        return !"off".equals(properties.effectiveProvider())
                && (properties.onlyUsers().isEmpty() || properties.onlyUsers().contains(ownerId));
    }

    /**
     * A aparência da ficha, campo → código da opção ({@code green}) ou o texto livre do autor; o prompt traduz para
     * inglês, filtra e ordena. Tudo passa antes pela {@link TraitCheck} (os rótulos também, para o texto livre de
     * campos com opção).
     */
    static IllustrationPrompt.Person person(KnownEntity character) {
        Map<String, String> traits = new LinkedHashMap<>();
        Map<String, String> shown = new LinkedHashMap<>();
        character.appearance().forEach((key, trait) -> {
            if (trait.value() != null && !trait.value().isBlank()) {
                traits.put(key, trait.value().strip());
                String label = trait.label() == null || trait.label().isBlank() ? trait.value() : trait.label();
                shown.put(key, label.strip());
            }
        });
        boolean minor = isMinor(character);
        TraitCheck.requireSafe(character.name(), shown, minor);
        TraitCheck.requireSafe(character.name(), traits, minor);
        return new IllustrationPrompt.Person(character.name(), traits);
    }

    private static ApiException busy() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "illustrations_busy",
                "Muita gente gerando ilustrações agora. Tente de novo em instantes; nada foi descontado.");
    }

    /**
     * Bebê, criança ou adolescente pela ficha (idade escrita ou aparente); sem idade, conta como menor (o filtro mais
     * rígido).
     */
    static boolean isMinor(KnownEntity character) {
        return CharacterAge.minor(character.appearance());
    }

    /** {@code minors}: há criança ou adolescente na imagem (filtro do gerador no mais rígido). */
    /** O que mudar, conferido: até 300 caracteres e sem as palavras barradas da ficha (nudez, sensualidade…). */
    static String change(Request request) {
        return change(request, true);
    }

    /** @param minors há criança ou adolescente na imagem: a sensualidade também é barrada */
    static String change(Request request, boolean minors) {
        return checkChange(request.change(), minors);
    }

    /**
     * O que mudar, conferido antes de gerar.
     *
     * @throws ApiException 422 {@code illustration_change_invalid} ou {@code illustration_change_blocked}
     */
    static String checkChange(String text, boolean minors) {
        String change = text == null ? "" : text.strip();
        if (change.length() > IllustrationPrompt.MAX_EXTRA) {
            throw ApiException.unprocessable("illustration_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        if (TraitCheck.blocked(change, minors)) {
            throw ApiException.unprocessable("illustration_change_blocked",
                    "O pedido de mudança tem palavras que a ilustração não aceita (nudez, roupa íntima, sensualidade). "
                            + "Reescreva o que mudar.");
        }
        return change;
    }

    /**
     * Com a imagem atual e o que mudar, o pedido vira um ajuste: a imagem atual entra como primeira referência e o
     * prompt pede para mudar só aquilo. Sem o que mudar, gera do zero como antes.
     */
    private Plan adjusted(Plan plan, Request request, UUID universeId) {
        String change = change(request, plan.minors());
        if (request.editImageId() == null || change.isEmpty()) {
            return plan;
        }
        String previous = universes.imageReference(universeId, request.editImageId())
                .orElseThrow(() -> ApiException.unprocessable("illustration_edit_missing",
                        "A imagem atual não está mais na galeria. Gere do zero."));
        List<String> references = new ArrayList<>();
        references.add(previous);
        references.addAll(plan.references());
        return new Plan(plan.kind(), IllustrationPrompt.adjust(change, plan.prompt()), plan.width(), plan.height(),
                references, plan.entityIds(), plan.caption(), plan.portraitFor(), plan.minors());
    }

    private record Plan(String kind, String prompt, int width, int height, List<String> references,
                        List<UUID> entityIds, String caption, UUID portraitFor, boolean minors) {
    }

    /** {@code portraitNames}: o nome de cada retrato em {@code references}, na mesma ordem. */
    private record Cast(List<UUID> ids, List<IllustrationPrompt.Person> people, List<String> references,
                        List<String> portraitNames, boolean minors) {
    }
}
