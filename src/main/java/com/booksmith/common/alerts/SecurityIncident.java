package com.booksmith.common.alerts;

/**
 * Um sinal de que algo pode estar errado, publicado como evento do Spring por quem o vê (login bloqueado, limite por
 * IP, erro inesperado, MFA errado demais). Quem conta e avisa é o módulo de notificação ({@code SecurityAlerts}).
 * Só metadados: nunca o e-mail, o código ou o texto.
 */
public record SecurityIncident(Kind kind, String detail) {

    public enum Kind {
        /** Conta bloqueada por 5 senhas erradas. */
        LOGIN_LOCKED,
        /** Um IP passou do limite de requisições por minuto. */
        RATE_LIMITED,
        /** Desafio do MFA encerrado por 5 códigos errados. */
        MFA_FAILED,
        /** Erro 500 na API. */
        SERVER_ERROR,
        /** Pessoa bateu num limite diário (PDF). */
        QUOTA_HIT,
        /** Imagem enviada foi para a revisão do admin (a moderação ficou em dúvida). */
        IMAGE_FLAGGED,
        /** Imagem enviada foi recusada pela moderação. */
        IMAGE_BLOCKED,
        /** O antivírus achou algo num arquivo enviado (que foi recusado). */
        FILE_INFECTED,
        /** E-mail de fora do domínio da empresa tentou entrar na equipe (convite ou login do backoffice). */
        STAFF_DOMAIN_REJECTED,
        /**
         * Um fornecedor pago com a chave do Booksmith recusou por falta de crédito; {@code detail} é o fornecedor
         * ({@code flux}: ilustrações; {@code fal}: vídeo da novela).
         */
        PROVIDER_NO_CREDIT,
        /** Uma conta chegou ao limite de armazenamento do plano ({@code detail}: o tipo do arquivo recusado). */
        STORAGE_FULL,
        /**
         * Memória da API alta por 10 minutos seguidos, mesmo depois da coleta de lixo: possível vazamento
         * ({@code detail}: o percentual do heap ocupado).
         */
        MEMORY_HIGH,
        /** Uma chamada à IA esperou demais na fila ({@code detail}: {@code fast} ou {@code slow}): a fila está enchendo. */
        AI_QUEUE_SLOW,
        /** Uma chamada à IA foi recusada por fila cheia, a pessoa viu "IA ocupada" ({@code detail}: a fila). */
        AI_BUSY,
        /** A Anthropic recusou por limite de pedidos da conta (429): é preciso subir o nível da conta lá. */
        AI_PROVIDER_LIMIT
    }
}
