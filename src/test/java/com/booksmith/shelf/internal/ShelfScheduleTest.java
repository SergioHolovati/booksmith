package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShelfScheduleTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID BOOK = UUID.randomUUID();
    private static final UUID WORK = UUID.randomUUID();
    private static final UUID C1 = UUID.randomUUID();
    private static final UUID C2 = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    private final Manuscripts manuscripts = mock(Manuscripts.class);
    private final ShelfPublishing publishing = mock(ShelfPublishing.class);
    private final ShelfNotifier notifier = mock(ShelfNotifier.class);
    private ShelfSchedule schedule;

    @BeforeEach
    void setUp() {
        when(manuscripts.plans(OWNER, BOOK)).thenReturn(List.of(
                new Manuscripts.ChapterPlan(C1, 1, "O farol", null, 900),
                new Manuscripts.ChapterPlan(C2, 2, "A maré", null, 1200)));
        when(publishing.ownedWorkId(OWNER, BOOK)).thenReturn(WORK);
        schedule = new ShelfSchedule(jdbc, manuscripts, publishing, notifier, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void refusesTimesTooSoonOrTooFarWithoutTouchingTheDatabase() {
        for (Instant at : new Instant[] {null, NOW, NOW.plus(Duration.ofMinutes(4)), NOW.plus(Duration.ofDays(401))}) {
            assertThatThrownBy(() -> schedule.replace(OWNER, BOOK, List.of(new ShelfSchedule.Entry(C1, at))))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo("shelf_schedule_time"));
        }
        verify(jdbc, never()).sql(anyString());
    }

    @Test
    void refusesChaptersOfAnotherBookRepeatsAndTooManyItems() {
        Instant later = NOW.plus(Duration.ofDays(1));
        assertThatThrownBy(() -> schedule.replace(OWNER, BOOK,
                List.of(new ShelfSchedule.Entry(UUID.randomUUID(), later))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_unknown_chapter"));
        assertThatThrownBy(() -> schedule.replace(OWNER, BOOK,
                List.of(new ShelfSchedule.Entry(C1, later), new ShelfSchedule.Entry(C1, later.plusSeconds(60)))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_schedule_repeated"));
        List<ShelfSchedule.Entry> many = new ArrayList<>();
        for (int i = 0; i <= ShelfSchedule.MAX_ITEMS; i++) {
            many.add(new ShelfSchedule.Entry(C1, later));
        }
        assertThatThrownBy(() -> schedule.replace(OWNER, BOOK, many))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_schedule_too_many"));
        verify(jdbc, never()).sql(anyString());
    }

    @Test
    void aRefusalAtReleaseTimeIsRecordedAndTheAuthorIsWarned() {
        ShelfSchedule.Due due = new ShelfSchedule.Due(WORK, BOOK, OWNER, "O Farol", List.of(C1));
        doThrow(ApiException.unprocessable("shelf_empty_chapter", "O capítulo \"O farol\" está vazio."))
                .when(publishing).release(OWNER, BOOK, List.of(C1));
        schedule.release(due);
        verify(jdbc).sql(contains("set failed_code"));
        verify(notifier).scheduleFailed(eq(OWNER), eq(BOOK), eq("O Farol"), contains("vazio"));
    }
}
