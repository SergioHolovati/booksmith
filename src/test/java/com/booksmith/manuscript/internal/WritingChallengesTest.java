package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class WritingChallengesTest {

    private static final ZoneId SP = ZoneId.of("America/Sao_Paulo");

    @Test
    void theNextMonthOpensInTheLastWeek() {
        assertThat(WritingChallenges.nextOpen(LocalDate.of(2027, 1, 24))).isFalse();
        assertThat(WritingChallenges.nextOpen(LocalDate.of(2027, 1, 25))).isTrue();
        assertThat(WritingChallenges.nextOpen(LocalDate.of(2027, 1, 31))).isTrue();
        assertThat(WritingChallenges.nextOpen(LocalDate.of(2027, 2, 22))).isTrue();
    }

    @Test
    void onlyTheOfferedGoalsAndOpenMonthsAreAcceptedWithoutTouchingTheDatabase() {
        JdbcClient jdbc = mock(JdbcClient.class);
        WritingChallenges challenges = new WritingChallenges(jdbc,
                Clock.fixed(Instant.parse("2027-01-10T15:00:00Z"), ZoneOffset.UTC));
        UUID owner = UUID.randomUUID();
        assertThatThrownBy(() -> challenges.join(owner, "2027-01", 123, SP))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("challenge_goal"));
        for (String month : new String[] {"2026-12", "2027-02", "2027-1", "' or 1=1 --"}) {
            assertThatThrownBy(() -> challenges.join(owner, month, 10_000, SP))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("challenge_closed"));
        }
        verify(jdbc, never()).sql(anyString());
    }
}
