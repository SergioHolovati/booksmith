package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Desafio de escrita do mês (24/12/2026): entrar com uma meta de palavras, acompanhar o progresso e ganhar o selo do
 * mês ao completar. O progresso é só o que a pessoa escreveu no editor no mês (own_words: sem colado, IA ou
 * importação), no fuso dela. Sem prêmio e sem ranking: o único número da comunidade é quantas pessoas participam.
 */
@Slf4j
@Service
public class WritingChallenges {

    public static final List<Integer> GOALS = List.of(5_000, 10_000, 30_000, 50_000);
    /** Nos últimos dias do mês já dá para entrar no do mês seguinte. */
    static final int NEXT_MONTH_OPENS_DAYS_BEFORE = 7;

    private final JdbcClient jdbc;
    private final Clock clock;

    WritingChallenges(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * O desafio do mês para a pessoa. {@code joined} falso: ainda não entrou (as metas possíveis estão em
     * {@code goals}). {@code next}: o mês seguinte, quando já abriu.
     */
    public record Challenge(String month, LocalDate starts, LocalDate ends, int daysLeft, long participants,
                            boolean joined, Integer goal, int words, boolean completed, List<Integer> goals,
                            String next, boolean joinedNext) {
    }

    @Transactional
    public Challenge current(UUID ownerId, ZoneId zone) {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        YearMonth month = YearMonth.from(today);
        Entry entry = entry(ownerId, month.toString());
        int words = entry == null ? 0 : wordsIn(ownerId, month);
        boolean completed = entry != null && (entry.completed() || words >= entry.goal());
        if (entry != null && completed && !entry.completed()) {
            jdbc.sql("""
                            update manuscript.challenge_entries set completed_at = :now
                             where owner_id = :owner and challenge = :month and completed_at is null
                            """)
                    .param("now", java.sql.Timestamp.from(Instant.now(clock))).param("owner", ownerId)
                    .param("month", month.toString()).update();
            log.info("Desafio {} completado por userId {}", month, ownerId);
        }
        String next = nextOpen(today) ? month.plusMonths(1).toString() : null;
        boolean joinedNext = next != null && entry(ownerId, next) != null;
        return new Challenge(month.toString(), month.atDay(1), month.atEndOfMonth(),
                (int) (month.atEndOfMonth().toEpochDay() - today.toEpochDay()) + 1, participants(month.toString()),
                entry != null, entry == null ? null : entry.goal(), words, completed, GOALS, next, joinedNext);
    }

    /** Entra (ou troca a meta) no desafio do mês atual ou, se já abriu, no do mês seguinte. */
    @Transactional
    public Challenge join(UUID ownerId, String month, int goal, ZoneId zone) {
        if (!GOALS.contains(goal)) {
            throw ApiException.unprocessable("challenge_goal", "Escolha uma das metas do desafio.");
        }
        LocalDate today = LocalDate.now(clock.withZone(zone));
        YearMonth current = YearMonth.from(today);
        String wanted = month == null || month.isBlank() ? current.toString() : month;
        boolean allowed = wanted.equals(current.toString())
                || (nextOpen(today) && wanted.equals(current.plusMonths(1).toString()));
        if (!allowed) {
            throw ApiException.unprocessable("challenge_closed", "Este desafio não está aberto.");
        }
        jdbc.sql("""
                        insert into manuscript.challenge_entries (owner_id, challenge, goal_words)
                        values (:owner, :month, :goal)
                        on conflict (owner_id, challenge) do update set goal_words = excluded.goal_words
                        """)
                .param("owner", ownerId).param("month", wanted).param("goal", goal).update();
        return current(ownerId, zone);
    }

    /** Sai do desafio do mês (o selo de um mês já completado fica). */
    @Transactional
    public Challenge leave(UUID ownerId, String month, ZoneId zone) {
        jdbc.sql("""
                        delete from manuscript.challenge_entries
                         where owner_id = :owner and challenge = :month and completed_at is null
                        """)
                .param("owner", ownerId).param("month", month == null ? "" : month).update();
        return current(ownerId, zone);
    }

    /** Os meses em que a pessoa completou o desafio, do mais novo ao mais antigo ("2027-01"). */
    @Transactional(readOnly = true)
    public List<String> completed(UUID ownerId) {
        return jdbc.sql("""
                        select challenge from manuscript.challenge_entries
                         where owner_id = :owner and completed_at is not null order by challenge desc limit 24
                        """)
                .param("owner", ownerId).query(String.class).list();
    }

    static boolean nextOpen(LocalDate today) {
        return today.lengthOfMonth() - today.getDayOfMonth() < NEXT_MONTH_OPENS_DAYS_BEFORE;
    }

    private int wordsIn(UUID ownerId, YearMonth month) {
        return jdbc.sql("""
                        select coalesce(sum(own_words), 0) from manuscript.writing_days
                         where owner_id = :owner and day between :from and :to
                        """)
                .param("owner", ownerId).param("from", month.atDay(1)).param("to", month.atEndOfMonth())
                .query(Integer.class).single();
    }

    private long participants(String month) {
        return jdbc.sql("select count(*) from manuscript.challenge_entries where challenge = :month")
                .param("month", month).query(Long.class).single();
    }

    private Entry entry(UUID ownerId, String month) {
        return jdbc.sql("""
                        select goal_words, completed_at is not null as completed
                          from manuscript.challenge_entries where owner_id = :owner and challenge = :month
                        """)
                .param("owner", ownerId).param("month", month)
                .query((rs, n) -> new Entry(rs.getInt("goal_words"), rs.getBoolean("completed")))
                .optional().orElse(null);
    }

    private record Entry(int goal, boolean completed) {
    }
}
