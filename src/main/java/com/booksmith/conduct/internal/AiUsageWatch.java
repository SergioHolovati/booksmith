package com.booksmith.conduct.internal;

import com.booksmith.common.conduct.ConductSignal;
import com.booksmith.common.time.RunAlone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Vigia o gasto de IA por conta (livro-caixa {@code ops.cost_events}, só o que é custo nosso): quem passou de
 * {@link ConductProperties#aiDailyUsd()} nas últimas 24 horas vira sugestão de strike por abuso de IA. Uma sugestão
 * por conta por dia; a equipe decide se é abuso (automação, revenda) ou uso intenso legítimo.
 */
@Slf4j
@Component
class AiUsageWatch {

    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");

    private final JdbcClient jdbc;
    private final StrikeService strikes;
    private final ConductProperties properties;
    private final Clock clock;
    private RunAlone runAlone;

    AiUsageWatch(JdbcClient jdbc, StrikeService strikes, ConductProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.strikes = strikes;
        this.properties = properties;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    private record Heavy(UUID userId, BigDecimal usd) {
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 600_000)
    void scan() {
        if (properties.aiDailyUsd() <= 0) {
            return;
        }
        RunAlone.run(runAlone, "conduta-ia", Duration.ofMinutes(10), this::check);
    }

    /** @return quantas contas passaram do limite */
    int check() {
        Instant now = Instant.now(clock);
        var heavy = jdbc.sql("""
                        select user_id, sum(usd) as usd from ops.cost_events
                        where user_id is not null and not paid_by_author and created_at > :since
                        group by user_id having sum(usd) > :limit""")
                .param("since", Timestamp.from(now.minus(Duration.ofHours(24))))
                .param("limit", BigDecimal.valueOf(properties.aiDailyUsd()))
                .query((rs, row) -> new Heavy(rs.getObject("user_id", UUID.class), rs.getBigDecimal("usd"))).list();
        LocalDate day = now.atZone(BRASILIA).toLocalDate();
        for (Heavy h : heavy) {
            strikes.suggest(new ConductSignal(h.userId(), ConductSignal.Kind.AI_ABUSE,
                    "Uso de inteligência artificial muito acima do normal (US$ "
                            + h.usd().setScale(2, java.math.RoundingMode.HALF_UP) + " em 24 horas)",
                    "ai:" + h.userId() + ":" + day));
        }
        if (!heavy.isEmpty()) {
            log.warn("Conduta: {} conta(s) passaram de US$ {} de IA em 24 horas", heavy.size(), properties.aiDailyUsd());
        }
        return heavy.size();
    }
}
