package com.booksmith.shelf.internal;

import com.booksmith.common.conduct.AccountBanChanged;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;

/**
 * Conta banida (conduta): as obras dela saem da vitrine e da leitura, com um motivo próprio. Desbanida: voltam só as
 * que saíram pelo banimento (as tiradas do ar pela moderação continuam fora). Nada é apagado.
 */
@Slf4j
@Component
class ShelfBans {

    static final String REASON = "Conta suspensa por descumprir as regras de uso.";

    private final JdbcClient jdbc;
    private final Clock clock;

    ShelfBans(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(AccountBanChanged change) {
        int changed = change.banned()
                ? jdbc.sql("""
                                update shelf.works set removed_at = :now, removed_reason = :reason
                                where owner_id = :owner and removed_at is null""")
                        .param("now", Timestamp.from(Instant.now(clock))).param("reason", REASON)
                        .param("owner", change.userId()).update()
                : jdbc.sql("""
                                update shelf.works set removed_at = null, removed_reason = null
                                where owner_id = :owner and removed_reason = :reason""")
                        .param("reason", REASON).param("owner", change.userId()).update();
        log.info("Estante: {} obra(s) de userId {} {}", changed, change.userId(),
                change.banned() ? "fora do ar (conta banida)" : "de volta (conta desbanida)");
    }
}
