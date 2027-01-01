package com.booksmith.marketing.internal;

import com.booksmith.common.time.RunAlone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * O resumo semanal do agente de marketing: toda segunda às 9h (Brasília), para cada livro cujo autor conversou com o
 * agente nos últimos 30 dias e ainda não recebeu resumo nesta semana. Sem busca na internet; até
 * {@code weekly-max} resumos por semana. Um livro que falha não para os outros.
 */
@Slf4j
@Component
class MarketingWeeklyDigest {

    private final JdbcClient jdbc;
    private final MarketingAgentService agent;
    private final MarketingService marketing;
    private final MarketingAgentProperties properties;
    private RunAlone runAlone;

    MarketingWeeklyDigest(JdbcClient jdbc, MarketingAgentService agent, MarketingService marketing,
                          MarketingAgentProperties properties) {
        this.jdbc = jdbc;
        this.agent = agent;
        this.marketing = marketing;
        this.properties = properties;
    }

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    private record Due(UUID bookId, UUID ownerId) {
    }

    @Scheduled(cron = "0 0 9 * * MON", zone = "America/Sao_Paulo")
    void weekly() {
        if (!properties.weekly() || !agent.enabled()) {
            return;
        }
        RunAlone.run(runAlone, "marketing-resumo", Duration.ofHours(2), this::run);
    }

    /** @return quantos resumos saíram */
    int run() {
        var due = jdbc.sql("""
                        select m.book_id, m.owner_id from marketing.agent_messages m
                        where m.role = 'author' and m.created_at > now() - interval '30 days'
                          and not exists (select 1 from marketing.agent_messages d where d.book_id = m.book_id
                                          and d.role = 'digest' and d.created_at > now() - interval '6 days')
                        group by m.book_id, m.owner_id
                        order by max(m.created_at) desc
                        limit :max""")
                .param("max", properties.weeklyMax())
                .query((rs, n) -> new Due(rs.getObject("book_id", UUID.class), rs.getObject("owner_id", UUID.class)))
                .list();
        int done = 0;
        for (Due d : due) {
            if (!marketing.available(d.ownerId())) {
                continue;
            }
            try {
                agent.digest(d.ownerId(), d.bookId());
                done++;
            } catch (RuntimeException e) {
                log.warn("Resumo semanal do marketing falhou no livro {}: {}", d.bookId(), e.getMessage());
            }
        }
        log.info("Resumo semanal do marketing: {} de {} livros", done, due.size());
        return done;
    }
}
