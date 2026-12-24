package com.booksmith.assist.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * O que as sugestões, a revisão e as perguntas dividem: o limite por pessoa em 24 horas, a fila e o registro de
 * uso, que guarda só metadados. O limite é de <b>usos</b>, não de chamadas: uma revisão completa do capítulo
 * (várias chamadas) conta um, pela revisão aberta em {@link #startReview}; um pedido de ideias ou uma pergunta
 * conta um.
 */
@Slf4j
@Component
public class AiUsage {

    /** Quanto um pedido espera na fila antes de desistir. */
    static final Duration QUEUE_WAIT = Duration.ofMinutes(2);
    /** Por quanto tempo uma revisão aberta aceita chamadas. */
    static final Duration REVIEW_TTL = Duration.ofHours(2);
    /** O registro de cada chamada da revisão; não conta na cota (conta a revisão aberta). */
    static final String REVIEW_KIND = "review";
    /** Comando por voz: centésimos de centavo cada, fora da cota de IA (tem o próprio teto diário). */
    static final String VOICE_KIND = "voice";

    private final IdeaModel model;
    private final AiProperties properties;
    private final SuggestionLogRepository repository;
    private final ReviewRunRepository runs;
    private final Clock clock;
    private final Semaphore gate;
    /** O plano de cada conta (null nos testes: vale o limite do servidor). */
    private final Entitlements entitlements;

    public AiUsage(IdeaModel model, AiProperties properties, SuggestionLogRepository repository,
                   ReviewRunRepository runs, Clock clock) {
        this(model, properties, repository, runs, clock, null);
    }

    @Autowired
    public AiUsage(IdeaModel model, AiProperties properties, SuggestionLogRepository repository,
                   ReviewRunRepository runs, Clock clock, Entitlements entitlements) {
        this.entitlements = entitlements;
        this.model = model;
        this.properties = properties;
        this.repository = repository;
        this.runs = runs;
        this.clock = clock;
        this.gate = new Semaphore(Math.max(1, properties.concurrency()), true);
    }

    public IdeaModel model() {
        return model;
    }

    /** O que o plano libera na novela; as contas sem limite e os testes (sem planos) ficam com o dos pagos. */
    public com.booksmith.billing.api.NovelaLimits novelaLimits(UUID ownerId) {
        if (entitlements == null || properties.unlimitedUsers().contains(ownerId)) {
            return com.booksmith.billing.api.NovelaLimits.PRECISE;
        }
        return com.booksmith.billing.api.NovelaLimits.of(entitlements.plan(ownerId));
    }

    /** O modelo do roteiro da novela pelo plano: o do roteiro (Sonnet) nos pagos; o do dia a dia (Haiku) no Grátis. */
    public IdeaModel novelaModel(UUID ownerId) {
        return novelaLimits(ownerId).preciseScript() ? model : model.basicScript();
    }

    public boolean enabled() {
        return !"off".equals(model.provider());
    }

    /** Usos na janela, pelo plano da conta; o {@code daily-limit} do servidor é só o teto. */
    public int limit(UUID ownerId) {
        if (properties.unlimitedUsers().contains(ownerId)) {
            return AiProperties.UNLIMITED;
        }
        return entitlements == null ? properties.dailyLimit()
                : Math.min(entitlements.limits(ownerId).aiUses(), properties.dailyLimit());
    }

    /** 24 horas nos planos pagos; 7 dias no Grátis. */
    public Duration window(UUID ownerId) {
        return entitlements == null ? Duration.ofDays(1) : entitlements.limits(ownerId).aiWindow();
    }

    /** Desligada → 503 {@code ai_disabled}; sem cota → 429 {@code ai_daily_limit}. */
    public void requireAvailable(UUID ownerId) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_disabled",
                    "As sugestões de IA estão desligadas neste servidor.");
        }
        if (remaining(ownerId) <= 0) {
            boolean week = window(ownerId).toDays() >= 7;
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_daily_limit",
                    ("Você já usou os %d usos de IA %s (revisões, ideias e perguntas). A "
                            + "formatação e o resto do app continuam livres.%s").formatted(limit(ownerId),
                            week ? "dos últimos 7 dias" : "das últimas 24 horas",
                            week ? " Nos planos pagos, a IA renova todo dia." : ""))
                    .withMessageKey(week ? "ai_daily_limit.week" : "ai_daily_limit.day").withArgs(limit(ownerId));
        }
    }

    /** Comandos por voz por dia: bem acima do uso normal, só para segurar abuso. */
    static final int VOICE_DAILY = 300;

    /** Desligada → 503 {@code ai_disabled}; passou do teto do dia → 429 {@code voice_limit}. Não usa a cota de IA. */
    public void requireVoiceAvailable(UUID ownerId) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_disabled",
                    "As sugestões de IA estão desligadas neste servidor.");
        }
        Instant dayAgo = Instant.now(clock).minus(Duration.ofDays(1));
        if (repository.countByUserIdAndKindAndCreatedAtAfter(ownerId, VOICE_KIND, dayAgo) >= VOICE_DAILY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "voice_limit",
                    "Muitos comandos de voz hoje. Use os botões de leitura ou tente amanhã.");
        }
    }

    public int remaining(UUID ownerId) {
        Instant since = Instant.now(clock).minus(window(ownerId));
        long used = repository.countByUserIdAndKindNotAndCreatedAtAfter(ownerId, REVIEW_KIND, since)
                - repository.countByUserIdAndKindAndCreatedAtAfter(ownerId, VOICE_KIND, since)
                + runs.countByUserIdAndCreatedAtAfter(ownerId, since);
        return (int) Math.max(0, limit(ownerId) - used);
    }

    /** Abre uma revisão com IA do capítulo: gasta um uso. Desligada → 503; sem cota → 429. */
    public UUID startReview(UUID ownerId, UUID chapterId, int maxCalls) {
        return startReview(ownerId, chapterId, maxCalls, "review", false);
    }

    /**
     * Como acima, dizendo o tipo ({@code review}, {@code rewrite}, {@code chapter}) e se usa o modelo mais preciso
     * (conta no limite semanal do plano).
     */
    public UUID startReview(UUID ownerId, UUID chapterId, int maxCalls, String kind, boolean precise) {
        requireAvailable(ownerId);
        return runs.save(ReviewRun.builder().userId(ownerId).chapterId(chapterId).maxCalls(maxCalls).kind(kind)
                .precise(precise).build()).getId();
    }

    /** A janela dos limites do modelo mais preciso. */
    static final Duration PRECISE_WINDOW = Duration.ofDays(7);

    /**
     * Quantas vezes o modelo mais preciso ainda pode ser usado nos últimos 7 dias, pelo plano: {@code review}
     * (furos e continuidade) ou {@code chapter} (reescrever o capítulo inteiro). Grátis = 0.
     */
    public int preciseRemaining(UUID ownerId, String kind) {
        int limit = preciseLimit(ownerId, kind);
        if (limit <= 0 || limit == AiProperties.UNLIMITED) {
            return limit;
        }
        Instant since = Instant.now(clock).minus(PRECISE_WINDOW);
        return (int) Math.max(0, limit - runs.countByUserIdAndPreciseTrueAndKindAndCreatedAtAfter(ownerId, kind, since));
    }

    /** O limite semanal do modelo mais preciso; sem plano conhecido (testes), 0. */
    public int preciseLimit(UUID ownerId, String kind) {
        if (properties.unlimitedUsers().contains(ownerId)) {
            return AiProperties.UNLIMITED;
        }
        if (entitlements == null) {
            return 0;
        }
        var limits = entitlements.limits(ownerId);
        return "chapter".equals(kind) ? limits.rewritesPerWeek() : limits.preciseReviewsPerWeek();
    }

    /**
     * Uma chamada dentro da revisão aberta. Revisão de outra pessoa ou capítulo, vencida ou sem chamadas → 422
     * {@code review_run_invalid} (o app abre outra, gastando outro uso).
     */
    public ReviewRun useReview(UUID ownerId, UUID runId, UUID chapterId) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_disabled",
                    "As sugestões de IA estão desligadas neste servidor.");
        }
        Instant after = Instant.now(clock).minus(REVIEW_TTL);
        if (runId == null || runs.use(runId, ownerId, chapterId, after) == 0) {
            throw ApiException.unprocessable("review_run_invalid",
                    "Esta revisão terminou ou expirou. Toque em \"Revisão com IA\" para começar outra.");
        }
        return runs.findById(runId).orElseThrow();
    }

    /**
     * Faz o pedido na vez da fila e registra o uso (só metadados) quando dá certo.
     *
     * @param count quantos itens vieram (ideias ou apontamentos), para o registro
     */
    public <T> T run(UUID ownerId, String kind, String field, String mode, Supplier<T> call,
                     java.util.function.ToIntFunction<T> count) {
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
        T result;
        long started = System.nanoTime();
        AiCallContext.open(ownerId);
        try {
            result = call.get();
        } finally {
            AiCallContext.close();
            gate.release();
        }
        int durationMs = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        int items = count.applyAsInt(result);
        repository.save(SuggestionLog.builder()
                .userId(ownerId).kind(kind).field(field).mode(mode)
                .provider(model.provider()).model(model.model())
                .durationMs(durationMs).ideaCount(items)
                .build());
        log.info("IA {} {} {} em {} ms ({}, {} itens)", kind, field, mode, durationMs, model.model(), items);
        return result;
    }

    private static ApiException busy() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_busy",
                "A IA está ocupada com outros pedidos. Tente de novo em um minuto.");
    }
}
