package com.booksmith.identity.internal.user;

import com.booksmith.common.conduct.AccountBanChanged;
import com.booksmith.identity.api.AccountBans;
import com.booksmith.identity.internal.security.SessionRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Guarda o banimento em identity.users (banned_at, ban_reason) e derruba as sessões de quem foi banido. */
@Slf4j
@Service
class AccountBanStore implements AccountBans {

    private final JdbcClient jdbc;
    private final SessionRegistry sessions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    AccountBanStore(JdbcClient jdbc, SessionRegistry sessions, ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public Optional<Ban> ban(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return jdbc.sql("select banned_at, ban_reason from identity.users where id = :id and banned_at is not null")
                .param("id", userId)
                .query((rs, row) -> new Ban(rs.getTimestamp("banned_at").toInstant(), rs.getString("ban_reason")))
                .optional();
    }

    @Override
    @Transactional
    public void banAccount(UUID userId, String reason) {
        int changed = jdbc.sql("""
                        update identity.users set banned_at = :at, ban_reason = :reason
                         where id = :id and banned_at is null""")
                .param("at", Timestamp.from(Instant.now(clock))).param("reason", reason == null ? "" : reason.strip())
                .param("id", userId).update();
        sessions.endAll(userId, null);
        if (changed > 0) {
            log.warn("Conta {} banida", userId);
            events.publishEvent(new AccountBanChanged(userId, true));
        }
    }

    @Override
    @Transactional
    public void unban(UUID userId) {
        int changed = jdbc.sql("update identity.users set banned_at = null, ban_reason = null where id = :id and banned_at is not null")
                .param("id", userId).update();
        if (changed > 0) {
            log.info("Conta {} desbanida", userId);
            events.publishEvent(new AccountBanChanged(userId, false));
        }
    }
}
