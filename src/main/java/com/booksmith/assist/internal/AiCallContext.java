package com.booksmith.assist.internal;

import java.util.UUID;

/**
 * Quem está pedindo a IA nesta thread, para o custo de cada chamada ao Claude cair na conta certa. O
 * {@link AiUsage#run} abre e fecha; fora dele (tarefas do sistema), o custo fica sem conta.
 */
final class AiCallContext {

    private static final ThreadLocal<UUID> OWNER = new ThreadLocal<>();

    private AiCallContext() {
    }

    static void open(UUID ownerId) {
        OWNER.set(ownerId);
    }

    static void close() {
        OWNER.remove();
    }

    static UUID owner() {
        return OWNER.get();
    }
}
