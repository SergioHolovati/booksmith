package com.booksmith.assist.internal;

import com.booksmith.assist.api.AiQueueStats;
import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.common.error.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * As filas das chamadas à IA. Duas, para o curto nunca esperar atrás do longo: a rápida (voz, ditado, perguntas,
 * ideias: segundos) e a lenta (revisão, reescrita, novela, esqueleto, fotos, linha do tempo: dezenas de segundos).
 * Cada uma tem a sua capacidade ({@link AiQueueProperties}); quem passa dela espera, em ordem de chegada, até
 * {@link #QUEUE_WAIT}, e depois recebe "IA ocupada". Na lenta, uma mesma conta tem no máximo {@code slowPerUser}
 * chamadas ao mesmo tempo. Mede a última hora (por minuto) para o Monitoramento e avisa a equipe
 * ({@link SecurityIncident}): espera longa, fila recusando e limite da conta na Anthropic.
 */
@Component
public class AiQueue implements AiQueueStats {

    static final Duration QUEUE_WAIT = Duration.ofMinutes(2);
    static final Set<String> SLOW_KINDS = Set.of("review", "novela", "skeleton", "transcribe", "timeline", "texts",
            "marketing-agent", "ornaments");
    /** O código que o {@link ClaudeIdeas} usa quando a Anthropic recusa por limite da conta (429). */
    static final String PROVIDER_LIMIT = "ai_provider_limit";

    enum Lane { FAST, SLOW }

    private static final int CALLS = 0;
    private static final int PEAK = 1;
    private static final int MAX_WAIT = 2;
    private static final int SLOW_WAITS = 3;
    private static final int BUSY = 4;
    private static final int PROVIDER = 0;
    private static final int USER_BUSY = 1;

    private final AiQueueProperties properties;
    private final ApplicationEventPublisher events;
    private final LongSupplier millis;
    private final Semaphore fast;
    private final Semaphore slow;
    private final MinuteWindow fastStats = new MinuteWindow(5, Set.of(PEAK, MAX_WAIT));
    private final MinuteWindow slowStats = new MinuteWindow(5, Set.of(PEAK, MAX_WAIT));
    private final MinuteWindow globalStats = new MinuteWindow(2, Set.of());
    private final ConcurrentHashMap<UUID, Integer> slowByUser = new ConcurrentHashMap<>();

    @Autowired
    AiQueue(AiQueueProperties properties, ApplicationEventPublisher events) {
        this(properties, events, System::currentTimeMillis);
    }

    AiQueue(AiQueueProperties properties, ApplicationEventPublisher events, LongSupplier millis) {
        this.properties = properties;
        this.events = events;
        this.millis = millis;
        this.fast = new Semaphore(properties.fast(), true);
        this.slow = new Semaphore(properties.slow(), true);
    }

    static Lane laneOf(String kind) {
        return SLOW_KINDS.contains(kind) ? Lane.SLOW : Lane.FAST;
    }

    /** Faz a chamada na vez dela. @throws ApiException 503 ai_busy (fila cheia); 429 ai_user_busy (lenta, por conta) */
    <T> T run(UUID ownerId, String kind, Supplier<T> call) {
        Lane lane = laneOf(kind);
        boolean isSlow = lane == Lane.SLOW;
        if (isSlow) {
            holdUser(ownerId);
        }
        try {
            return inLane(lane, call);
        } finally {
            if (isSlow) {
                slowByUser.computeIfPresent(ownerId, (id, n) -> n <= 1 ? null : n - 1);
            }
        }
    }

    private void holdUser(UUID ownerId) {
        int limit = properties.slowPerUser();
        boolean[] over = {false};
        slowByUser.compute(ownerId, (id, n) -> {
            int now = n == null ? 0 : n;
            if (now >= limit) {
                over[0] = true;
                return n;
            }
            return now + 1;
        });
        if (over[0]) {
            globalStats.add(minute(), USER_BUSY, 1);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_user_busy",
                    "Você já tem pedidos de IA em andamento. Espere terminarem e tente de novo.");
        }
    }

    private <T> T inLane(Lane lane, Supplier<T> call) {
        Semaphore gate = lane == Lane.FAST ? fast : slow;
        MinuteWindow stats = lane == Lane.FAST ? fastStats : slowStats;
        String name = lane.name().toLowerCase(java.util.Locale.ROOT);
        long started = millis.getAsLong();
        boolean acquired;
        try {
            acquired = gate.tryAcquire(QUEUE_WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy().causedBy(e);
        }
        long waited = millis.getAsLong() - started;
        long minute = minute();
        stats.add(minute, MAX_WAIT, waited);
        if (waited >= properties.slowWaitSeconds() * 1000L) {
            stats.add(minute, SLOW_WAITS, 1);
            publish(SecurityIncident.Kind.AI_QUEUE_SLOW, name);
        }
        if (!acquired) {
            stats.add(minute, BUSY, 1);
            publish(SecurityIncident.Kind.AI_BUSY, name);
            throw busy();
        }
        try {
            stats.add(minute, CALLS, 1);
            stats.add(minute, PEAK, capacity(lane) - gate.availablePermits());
            return call.get();
        } catch (ApiException e) {
            if (PROVIDER_LIMIT.equals(e.getCode())) {
                globalStats.add(minute(), PROVIDER, 1);
                publish(SecurityIncident.Kind.AI_PROVIDER_LIMIT, name);
            }
            throw e;
        } finally {
            gate.release();
        }
    }

    @Override
    public Report report() {
        long now = minute();
        return new Report(List.of(lane(Lane.FAST, fast, fastStats, now), lane(Lane.SLOW, slow, slowStats, now)),
                globalStats.total(now, PROVIDER), globalStats.total(now, USER_BUSY), properties.slowPerUser(),
                properties.slowWaitSeconds());
    }

    private AiQueueStats.Lane lane(Lane lane, Semaphore gate, MinuteWindow stats, long now) {
        int capacity = capacity(lane);
        return new AiQueueStats.Lane(lane.name().toLowerCase(java.util.Locale.ROOT), capacity,
                capacity - gate.availablePermits(), gate.getQueueLength(), stats.total(now, CALLS),
                (int) stats.total(now, PEAK), stats.total(now, MAX_WAIT), stats.total(now, SLOW_WAITS),
                stats.total(now, BUSY));
    }

    private int capacity(Lane lane) {
        return lane == Lane.FAST ? properties.fast() : properties.slow();
    }

    private long minute() {
        return millis.getAsLong() / 60_000;
    }

    private void publish(SecurityIncident.Kind kind, String detail) {
        if (events != null) {
            events.publishEvent(new SecurityIncident(kind, detail));
        }
    }

    private static ApiException busy() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_busy",
                "A IA está ocupada com outros pedidos. Tente de novo em um minuto.");
    }

    /** Contagens dos últimos 60 minutos, um balde por minuto: soma ou máximo, conforme a medida. */
    static final class MinuteWindow {
        private static final int SLOTS = 60;
        private final long[] stamp = new long[SLOTS];
        private final long[][] values;
        private final Set<Integer> maxMetrics;

        MinuteWindow(int metrics, Set<Integer> maxMetrics) {
            this.values = new long[metrics][SLOTS];
            this.maxMetrics = maxMetrics;
            java.util.Arrays.fill(stamp, -1);
        }

        synchronized void add(long minute, int metric, long value) {
            int slot = (int) (minute % SLOTS);
            if (stamp[slot] != minute) {
                stamp[slot] = minute;
                for (long[] metricValues : values) {
                    metricValues[slot] = 0;
                }
            }
            values[metric][slot] = maxMetrics.contains(metric) ? Math.max(values[metric][slot], value)
                    : values[metric][slot] + value;
        }

        synchronized long total(long minute, int metric) {
            long out = 0;
            for (int slot = 0; slot < SLOTS; slot++) {
                if (stamp[slot] > minute - SLOTS && stamp[slot] <= minute) {
                    out = maxMetrics.contains(metric) ? Math.max(out, values[metric][slot]) : out + values[metric][slot];
                }
            }
            return out;
        }
    }
}
