package com.booksmith.assist.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * As filas de chamadas à IA ({@code booksmith.ai.queue}). Os números são do servidor todo (todas as pessoas): o teto
 * de verdade é o limite de pedidos por minuto da conta na Anthropic, que sobe com o uso. Ao crescer, suba aqui (sem
 * mexer no código) e veja no Monitoramento do backoffice se a fila encheu.
 *
 * @param fast            chamadas curtas ao mesmo tempo (voz, ditado, perguntas, ideias: 1 a 5 s)
 * @param slow            chamadas longas ao mesmo tempo (revisão, reescrita, novela, esqueleto, fotos, linha do tempo)
 * @param slowPerUser     chamadas longas de uma mesma conta ao mesmo tempo (nenhuma conta ocupa a fila sozinha)
 * @param slowWaitSeconds espera na fila a partir da qual conta como lenta (alerta antes de a fila recusar)
 */
@ConfigurationProperties("booksmith.ai.queue")
public record AiQueueProperties(int fast, int slow, int slowPerUser, int slowWaitSeconds) {

    public AiQueueProperties {
        fast = Math.max(1, fast);
        slow = Math.max(1, slow);
        slowPerUser = Math.max(1, slowPerUser);
        slowWaitSeconds = slowWaitSeconds <= 0 ? 15 : slowWaitSeconds;
    }

    /** Os padrões, para os testes que montam o {@link AiUsage} à mão. */
    static AiQueueProperties defaults() {
        return new AiQueueProperties(48, 32, 2, 15);
    }
}
