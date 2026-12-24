package com.booksmith.assist.internal;

import com.booksmith.assist.api.AiQueueStats;
import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiQueueTest {

    private static final UUID ANA = UUID.randomUUID();
    private static final UUID BIA = UUID.randomUUID();
    private final List<Object> events = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final AiQueue queue = new AiQueue(new AiQueueProperties(2, 1, 1, 15), events::add, clock::get);

    private AiQueueStats.Lane lane(String name) {
        return queue.report().lanes().stream().filter(l -> l.lane().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void shortAndLongCallsGoToSeparateLanes() {
        assertThat(AiQueue.laneOf("voice")).isEqualTo(AiQueue.Lane.FAST);
        assertThat(AiQueue.laneOf("ask")).isEqualTo(AiQueue.Lane.FAST);
        assertThat(AiQueue.laneOf("review")).isEqualTo(AiQueue.Lane.SLOW);
        assertThat(AiQueue.laneOf("novela")).isEqualTo(AiQueue.Lane.SLOW);

        assertThat(queue.run(ANA, "voice", () -> "ok")).isEqualTo("ok");
        assertThat(queue.run(ANA, "review", () -> "ok")).isEqualTo("ok");

        assertThat(lane("fast").calls()).isEqualTo(1);
        assertThat(lane("slow").calls()).isEqualTo(1);
        assertThat(lane("fast").capacity()).isEqualTo(2);
        assertThat(lane("slow").running()).isZero();
    }

    @Test
    void aLongCallRunningDoesNotBlockShortOnes() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> review = pool.submit(() -> queue.run(BIA, "review", () -> {
                inside.countDown();
                await(release);
                return "revisão";
            }));
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
            // A lenta está cheia (capacidade 1), mas a rápida atende na hora
            assertThat(queue.run(ANA, "voice", () -> "voz")).isEqualTo("voz");
            assertThat(lane("slow").running()).isEqualTo(1);
            assertThat(lane("slow").peak()).isEqualTo(1);
            release.countDown();
            assertThat(review.get(5, TimeUnit.SECONDS)).isEqualTo("revisão");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void oneAccountCannotTakeMoreThanItsShareOfTheSlowLane() throws Exception {
        AiQueue roomy = new AiQueue(new AiQueueProperties(2, 4, 1, 15), events::add, clock::get);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> roomy.run(ANA, "review", () -> {
                inside.countDown();
                await(release);
                return "1";
            }));
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> roomy.run(ANA, "novela", () -> "2"))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("ai_user_busy"));
            // Outra conta passa; a rápida da mesma conta também
            assertThat(roomy.run(BIA, "review", () -> "bia")).isEqualTo("bia");
            assertThat(roomy.run(ANA, "voice", () -> "voz")).isEqualTo("voz");
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            // Terminou: a conta volta a poder
            assertThat(roomy.run(ANA, "review", () -> "de novo")).isEqualTo("de novo");
            assertThat(roomy.report().userBusy()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void providerLimitIsCountedAndAlerted() {
        assertThatThrownBy(() -> queue.run(ANA, "ask", () -> {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, AiQueue.PROVIDER_LIMIT, "limite");
        })).isInstanceOf(ApiException.class);

        assertThat(queue.report().providerLimited()).isEqualTo(1);
        assertThat(events).containsExactly(new SecurityIncident(SecurityIncident.Kind.AI_PROVIDER_LIMIT, "fast"));
        assertThat(lane("fast").running()).isZero();
    }

    @Test
    void statsCoverOnlyTheLastHour() {
        queue.run(ANA, "voice", () -> "ok");
        clock.addAndGet(61 * 60_000L);
        queue.run(ANA, "voice", () -> "ok");
        assertThat(lane("fast").calls()).isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
