package com.booksmith.identity.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Banimento de conta (conduta): banida, a pessoa não entra (login, Google, renovação de sessão) e as sessões abertas
 * caem. Nada é apagado; desbanir devolve tudo. Cada mudança avisa os outros módulos
 * ({@link com.booksmith.common.conduct.AccountBanChanged}).
 */
public interface AccountBans {

    /** @param reason o motivo que a pessoa lê ao tentar entrar */
    record Ban(Instant bannedAt, String reason) {
    }

    Optional<Ban> ban(UUID userId);

    default boolean banned(UUID userId) {
        return ban(userId).isPresent();
    }

    /** Bane (idempotente: quem já está banido continua com o motivo original). */
    void banAccount(UUID userId, String reason);

    /** Desbane (idempotente). */
    void unban(UUID userId);
}
