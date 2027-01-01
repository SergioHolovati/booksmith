package com.booksmith.assist.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O agente de marketing (01/01/2027): conversa com o autor sobre a divulgação do livro, pesquisa na internet (clubes,
 * podcasts, eventos, livrarias) e propõe ações pelas ferramentas que o módulo de marketing oferece. As ferramentas só
 * registram a proposta: quem aplica é o autor, com um toque, depois. O custo de cada chamada vai para o livro-caixa,
 * na conta do autor. Não gasta a cota comum de IA: os limites do agente ficam no marketing.
 */
public interface MarketingAgent {

    /** Rodadas de ferramenta por resposta: o modelo propõe, recebe "registrado" e termina o texto. */
    int MAX_ROUNDS = 6;

    /**
     * Uma ferramenta que o modelo pode chamar.
     *
     * @param properties o JSON Schema de cada campo da entrada
     * @param required   os campos obrigatórios
     */
    record ToolSpec(String name, String description, Map<String, Object> properties, List<String> required) {
    }

    /** Uma fala da conversa: do autor ou do agente. */
    record Turn(boolean fromAuthor, String text) {
    }

    /** Uma chamada de ferramenta: o nome e a entrada como o modelo mandou (ainda sem conferir). */
    record Call(String tool, Map<String, Object> input) {
    }

    /** Uma página que a busca na internet leu. */
    record Source(String title, String url) {
    }

    /**
     * @param text     o texto da resposta
     * @param calls    as ferramentas chamadas, na ordem
     * @param sources  as páginas lidas na busca (sem repetir)
     * @param searches quantas buscas foram feitas
     */
    record Reply(String text, List<Call> calls, List<Source> sources, int searches) {
    }

    boolean enabled();

    /**
     * Uma resposta do agente.
     *
     * @param system      as instruções e o retrato do livro (kit, página, posts, números)
     * @param history     a conversa até aqui, terminando na fala do autor
     * @param tools       as ferramentas de proposta
     * @param webSearches buscas permitidas nesta resposta (0 = sem busca)
     * @throws com.booksmith.common.error.ApiException 503 {@code ai_disabled} ou {@code ai_unavailable}; 422
     *                                                 {@code ai_refused}; 503/429 da fila
     */
    Reply reply(UUID ownerId, String system, List<Turn> history, List<ToolSpec> tools, int webSearches);
}
