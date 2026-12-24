package com.booksmith.assist.api;

import java.util.List;

/**
 * Como está a fila de chamadas à IA (para o Monitoramento do backoffice): duas filas, a rápida (voz, ditado,
 * perguntas, ideias) e a lenta (revisão, reescrita, roteiro da novela, esqueleto, fotos, linha do tempo). Cada
 * servidor mede a si mesmo; os números da última hora são por minuto, guardados na memória.
 */
public interface AiQueueStats {

    Report report();

    /**
     * @param lane          {@code fast} ou {@code slow}
     * @param capacity      chamadas ao mesmo tempo nesta fila (o resto espera)
     * @param running       rodando agora
     * @param waiting       esperando agora
     * @param calls         chamadas feitas na última hora
     * @param peak          o máximo rodando ao mesmo tempo na última hora (igual à capacidade = a fila encheu)
     * @param maxWaitMillis a maior espera na fila na última hora
     * @param slowWaits     chamadas que esperaram mais de {@code slowWaitSeconds} na última hora
     * @param busy          recusadas por fila cheia ("IA ocupada") na última hora
     */
    record Lane(String lane, int capacity, int running, int waiting, long calls, int peak, long maxWaitMillis,
                long slowWaits, long busy) {
    }

    /**
     * @param providerLimited chamadas recusadas pela Anthropic por limite da conta (429) na última hora
     * @param userBusy        pedidos lentos recusados porque a pessoa já tinha {@code perUser} rodando
     */
    record Report(List<Lane> lanes, long providerLimited, long userBusy, int perUser, int slowWaitSeconds) {
    }
}
