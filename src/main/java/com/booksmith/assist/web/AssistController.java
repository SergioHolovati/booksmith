package com.booksmith.assist.web;

import com.booksmith.assist.internal.AskService;
import com.booksmith.assist.internal.AssistService;
import com.booksmith.assist.internal.BookTextsService;
import com.booksmith.assist.internal.CharacterSuggestionService;
import com.booksmith.assist.internal.CoverIdeasService;
import com.booksmith.assist.internal.PunctuationService;
import com.booksmith.assist.internal.SkeletonService;
import com.booksmith.assist.internal.TimelineSuggestionService;
import com.booksmith.assist.internal.TranscriptionService;
import com.booksmith.assist.internal.VoiceCommandService;
import com.booksmith.assist.internal.ReviewService;
import com.booksmith.billing.api.Entitlements;
import com.booksmith.identity.api.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Sugestões de IA (§4.11): o app pergunta se estão ligadas e pede ideias ou perguntas para um campo. */
@RestController
@RequestMapping("/api/v1/assist")
@RequiredArgsConstructor
class AssistController {

    private final AssistService assistService;
    private final ReviewService reviewService;
    private final AskService askService;
    private final BookTextsService bookTextsService;
    private final CharacterSuggestionService characterSuggestions;
    private final CoverIdeasService coverIdeas;
    private final com.booksmith.assist.internal.OrnamentDesignService ornamentDesigns;
    private final TimelineSuggestionService timelineSuggestions;
    private final SkeletonService skeletons;
    private final PunctuationService punctuation;
    private final TranscriptionService transcription;
    private final VoiceCommandService voice;
    private final CurrentUser currentUser;
    private final Entitlements entitlements;

    @GetMapping("/status")
    AssistService.Status status() {
        var limits = entitlements.limits(currentUser.id());
        return assistService.status(currentUser.id()).withPlan(limits.writerTools(), limits.aiCover());
    }

    @PostMapping("/suggestions")
    AssistService.Result suggest(@RequestBody AssistService.Request request) {
        return assistService.suggest(currentUser.id(), request);
    }

    /** Abre a revisão com IA do capítulo: gasta um uso da cota (as chamadas seguintes usam o id devolvido). */
    @PostMapping("/review/start")
    ReviewService.StartResult startReview(@RequestBody ReviewService.StartRequest request) {
        return reviewService.start(currentUser.id(), request);
    }

    /**
     * Antes de abrir: as revisões com o modelo mais preciso e as reescritas inteiras que restam na semana, e as
     * palavras escritas pelo autor no capítulo.
     */
    @GetMapping("/review/allowance")
    ReviewService.Allowance reviewAllowance(@RequestParam UUID bookId,
                                            @RequestParam UUID chapterId) {
        return reviewService.allowance(currentUser.id(), bookId, chapterId);
    }

    /** Revisão do capítulo: a formatação (regras, livre) ou uma das revisões com IA, uma parte por vez. */
    @PostMapping("/review")
    ReviewService.Result review(@RequestBody ReviewService.Request request) {
        return reviewService.review(currentUser.id(), request);
    }

    /** Textos do livro (sinopse, "sobre o autor", fichas) sem IA: ortografia, formatação e nomes divergentes. */
    @PostMapping("/book-texts/check")
    BookTextsService.Result checkBookTexts(@RequestBody BookTextsRequest request) {
        return bookTextsService.check(currentUser.id(), request.bookId());
    }

    /** Textos do livro contra a história, com IA (gasta um uso): fatos que divergem. */
    @PostMapping("/book-texts/compare")
    BookTextsService.Result compareBookTexts(@RequestBody BookTextsRequest request) {
        return bookTextsService.compare(currentUser.id(), request.bookId());
    }

    /** Aplica as correções marcadas na sinopse, no "sobre o autor" e nas fichas (cada trecho é conferido antes). */
    @PostMapping("/book-texts/apply")
    BookTextsService.ApplyResult applyBookTexts(@RequestBody BookTextsFixes request) {
        return bookTextsService.apply(currentUser.id(), request.bookId(), request.fixes());
    }

    record BookTextsRequest(UUID bookId) {
    }

    record BookTextsFixes(UUID bookId, List<BookTextsService.Fix> fixes) {
    }

    /** "Pergunte ao seu livro": a resposta da IA, com os trechos de origem conferidos contra o texto. */
    @PostMapping("/ask")
    AskService.Result ask(@RequestBody AskService.Request request) {
        return askService.ask(currentUser.id(), request);
    }

    /** Temas de capa a partir de um capítulo: um uso de IA; o autor escolhe um no Estúdio. */
    @PostMapping("/cover-ideas")
    CoverIdeasService.Result coverIdeas(@RequestBody CoverIdeasService.Request request) {
        entitlements.requireFeature(currentUser.id(), entitlements.limits(currentUser.id()).aiCover(),
                "A capa com IA a partir de um capítulo");
        return coverIdeas.suggest(currentUser.id(), request);
    }

    record OrnamentsRequest(UUID bookId) {
    }

    /**
     * Ornamentos de canto com o tema do livro: a IA desenha 3, que vão para "Meus ornamentos". Um uso de IA; planos
     * pagos (402 {@code plan_feature} no Grátis).
     */
    @PostMapping("/ornaments")
    com.booksmith.assist.internal.OrnamentDesignService.Result ornaments(@RequestBody OrnamentsRequest request) {
        requireWriterTools("Criar ornamento com IA");
        if (request == null || request.bookId() == null) {
            throw com.booksmith.common.error.ApiException.unprocessable("book_required", "Escolha o livro.");
        }
        return ornamentDesigns.design(currentUser.id(), request.bookId());
    }

    record CharactersRequest(UUID bookId) {
    }

    /** Personagens do livro que ainda não têm ficha: um uso de IA (se o filtro não achar ninguém novo, nenhum). */
    @PostMapping("/characters")
    CharacterSuggestionService.Result characters(@RequestBody CharactersRequest request) {
        return characterSuggestions.suggest(currentUser.id(), request.bookId());
    }

    /** {@code characterId}: só a linha do tempo desse personagem; sem ele, a do livro todo. */
    /** Montar o esqueleto do livro com o modelo mais preciso: propõe os próximos capítulos; nada é criado. */
    @PostMapping("/books/{bookId}/skeleton")
    SkeletonService.Result skeleton(@org.springframework.web.bind.annotation.PathVariable UUID bookId,
                                    @RequestBody @jakarta.validation.Valid SkeletonRequest request) {
        return skeletons.propose(currentUser.id(), bookId,
                new SkeletonService.Request(request.premise(), request.chapters(), request.structure(), request.wishes()));
    }

    /** Quantos esqueletos ainda cabem na semana (0 no Grátis). */
    /** {@code paid}: o plano tem o modelo preciso (no Grátis o esqueleto não existe; no pago, só acabou a semana). */
    record SkeletonQuota(int remaining, boolean paid) {
    }

    @GetMapping("/skeleton/quota")
    SkeletonQuota skeletonQuota() {
        return new SkeletonQuota(skeletons.remaining(currentUser.id()), skeletons.paid(currentUser.id()));
    }

    record SkeletonRequest(@jakarta.validation.constraints.Size(max = 3000) String premise,
                           @jakarta.validation.constraints.Min(3) @jakarta.validation.constraints.Max(40) Integer chapters,
                           @jakarta.validation.constraints.Size(max = 120) String structure,
                           @jakarta.validation.constraints.Size(max = 500) String wishes) {
    }

    record TimelineRequest(UUID bookId, UUID characterId) {
    }

    /** Acontecimentos do livro para a linha do tempo (sem repetir os que já estão lá): um uso de IA. */
    @PostMapping("/timeline")
    TimelineSuggestionService.Result timeline(@RequestBody TimelineRequest request) {
        requireWriterTools("As sugestões da IA na linha do tempo");
        return timelineSuggestions.suggest(currentUser.id(), request.bookId(), request.characterId());
    }

    record PunctuateRequest(@jakarta.validation.constraints.Size(max = 200) List<String> paragraphs) {
    }

    /** Pontuar o trecho ditado (só pontuação e maiúsculas): um uso de IA. */
    @PostMapping("/punctuate")
    PunctuationService.Result punctuate(@RequestBody @jakarta.validation.Valid PunctuateRequest request) {
        requireWriterTools("Pontuar o ditado com IA");
        return punctuation.punctuate(currentUser.id(), request.paragraphs());
    }

    /**
     * O texto de fotos (caderno, folhas impressas) para importar no livro: um uso de IA por envio, até 6 fotos. Nada
     * é guardado; o app mostra o texto para o autor conferir antes de importar.
     */
    @PostMapping(path = "/transcribe", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    TranscriptionService.Result transcribe(@RequestParam UUID bookId,
                                           @org.springframework.web.bind.annotation.RequestPart("photos")
                                           List<org.springframework.web.multipart.MultipartFile> photos) {
        requireWriterTools("Transcrever fotos do caderno");
        List<byte[]> files = new java.util.ArrayList<>();
        for (var photo : photos) {
            if (photo.getSize() > 8L * 1024 * 1024) {
                throw com.booksmith.common.error.ApiException.unprocessable("transcribe_photo_too_large",
                        "Uma das fotos é grande demais.");
            }
            try {
                files.add(photo.getBytes());
            } catch (java.io.IOException e) {
                throw com.booksmith.common.error.ApiException.unprocessable("import_failed",
                        "Não conseguimos receber o arquivo. Tente de novo.").causedBy(e);
            }
        }
        return transcription.transcribe(currentUser.id(), bookId, files);
    }

    record VoiceRequest(@jakarta.validation.constraints.NotNull UUID bookId, String text, Integer current) {
    }

    /**
     * Comando por voz em frase livre: a ação (ler, pausar, navegar, abrir) e os capítulos. Todos os planos; fora da
     * cota de IA, com teto diário próprio. Nada muda no livro.
     */
    @PostMapping("/voice-command")
    VoiceCommandService.Command voiceCommand(@RequestBody @jakarta.validation.Valid VoiceRequest request) {
        return voice.interpret(currentUser.id(), request.bookId(), request.text(), request.current());
    }

    /** Ferramentas dos planos pagos (402 {@code plan_feature} no Grátis). */
    private void requireWriterTools(String feature) {
        entitlements.requireFeature(currentUser.id(), entitlements.limits(currentUser.id()).writerTools(), feature);
    }
}
