package com.booksmith.marketing.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * O agente de marketing (01/01/2027), parte do plano Autor+.
 *
 * @param enabled            liga o agente ({@code MARKETING_AGENT_ENABLED})
 * @param messages           mensagens do autor ao agente na janela, somando os livros
 * @param searches           buscas na internet na janela, somando os livros
 * @param windowDays         a janela dos limites, em dias (30: por mês)
 * @param searchesPerMessage buscas que uma resposta pode fazer
 * @param weekly             o resumo semanal automático (toda segunda de manhã) para quem conversou no último mês
 * @param weeklyMax          teto de resumos por semana (custo)
 */
@ConfigurationProperties("booksmith.marketing.agent")
public record MarketingAgentProperties(boolean enabled, int messages, int searches, int windowDays,
                                       int searchesPerMessage, boolean weekly, int weeklyMax) {

    public MarketingAgentProperties {
        messages = Math.max(0, messages);
        searches = Math.max(0, searches);
        windowDays = Math.clamp(windowDays, 1, 90);
        searchesPerMessage = Math.clamp(searchesPerMessage, 0, 5);
        weeklyMax = Math.max(0, weeklyMax);
    }
}
