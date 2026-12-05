package com.booksmith.billing.internal;

import com.booksmith.billing.api.Wallet;
import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O saldo pré-pago (05/12/2026). O saldo de cada conta fica em {@code billing.wallets} e só muda por um
 * {@code update … where balance_cents >= :valor}, então nunca fica negativo nem com dois pedidos ao mesmo tempo; cada
 * movimento vai para o extrato ({@code billing.wallet_entries}).
 */
@Slf4j
@Service
public class WalletService implements Wallet {

    /** Reserva que ninguém resolveu depois disto foi esquecida (o vídeo desiste em 20 min): volta para o saldo. */
    static final Duration STALE_HOLD = Duration.ofHours(3);
    /** Crédito dado pela equipe, por vez. */
    static final long MAX_GRANT_CENTS = 50_000;

    private final JdbcClient jdbc;
    private final WalletProperties properties;
    private final Clock clock;

    WalletService(JdbcClient jdbc, WalletProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    /** Uma linha do extrato. */
    public record Entry(UUID id, String kind, String status, long amountCents, String reason, UUID refId, String note,
                        Instant createdAt) {
    }

    /** Um pacote de recarga: o valor pago e o bônus que entra junto. */
    public record Pack(long cents, long bonusCents) {
    }

    @Override
    public boolean enabled() {
        return properties.enabled();
    }

    @Override
    public long balance(UUID userId) {
        return jdbc.sql("select balance_cents from billing.wallets where user_id = :user").param("user", userId)
                .query(Long.class).optional().orElse(0L);
    }

    @Override
    public long videoCentsPerSecond(String provider, String resolution) {
        String key = (provider == null ? "fal" : provider) + ("480p".equals(resolution) ? "-draft" : "");
        return properties.videoCentsPerSecond().getOrDefault(key, 0L);
    }

    @Override
    public long videoCents(String provider, String resolution, int seconds, boolean edit) {
        return videoCentsPerSecond(provider, resolution) * Math.max(0, seconds) * (edit ? 2 : 1);
    }

    public List<Pack> packs() {
        List<Pack> packs = new java.util.ArrayList<>();
        for (int i = 0; i < properties.packs().size(); i++) {
            long cents = properties.packs().get(i);
            packs.add(new Pack(cents, cents * properties.bonus(i) / 100));
        }
        return packs;
    }

    public Map<String, Long> prices() {
        return properties.videoCentsPerSecond();
    }

    @Override
    @Transactional
    public UUID reserve(UUID userId, long cents, String reason, UUID refId) {
        if (cents <= 0) {
            throw new IllegalArgumentException("valor da reserva precisa ser positivo");
        }
        int taken = jdbc.sql("""
                        update billing.wallets set balance_cents = balance_cents - :cents, updated_at = :now
                         where user_id = :user and balance_cents >= :cents
                        """)
                .param("cents", cents).param("now", now()).param("user", userId).update();
        if (taken == 0) {
            long balance = balance(userId);
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "wallet_insufficient",
                    "Saldo insuficiente: custa " + brl(cents) + " e o seu saldo é " + brl(balance) + ". Recarregue em Saldo.",
                    Map.of("priceCents", cents, "balanceCents", balance));
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into billing.wallet_entries (id, user_id, kind, status, amount_cents, reason, ref_id, created_at)
                        values (:id, :user, 'hold', 'held', :amount, :reason, :ref, :now)
                        """)
                .param("id", id).param("user", userId).param("amount", -cents).param("reason", reason)
                .param("ref", refId).param("now", now()).update();
        log.info("Saldo: reserva {} de {} centavos ({}) para userId {}", id, cents, reason, userId);
        return id;
    }

    @Override
    @Transactional
    public void capture(UUID holdId) {
        if (holdId == null) {
            return;
        }
        int done = jdbc.sql("""
                        update billing.wallet_entries set status = 'captured', settled_at = :now
                         where id = :id and status = 'held'
                        """)
                .param("now", now()).param("id", holdId).update();
        if (done > 0) {
            log.info("Saldo: reserva {} cobrada", holdId);
        }
    }

    @Override
    @Transactional
    public void release(UUID holdId) {
        if (holdId == null) {
            return;
        }
        record Held(UUID userId, long amount) {
        }
        Held held = jdbc.sql("""
                        update billing.wallet_entries set status = 'released', settled_at = :now
                         where id = :id and status = 'held'
                        returning user_id, amount_cents
                        """)
                .param("now", now()).param("id", holdId)
                .query((rs, i) -> new Held(rs.getObject(1, UUID.class), rs.getLong(2))).optional().orElse(null);
        if (held != null) {
            add(held.userId(), -held.amount());
            log.info("Saldo: reserva {} devolvida", holdId);
        }
    }

    /** Recarga paga ou crédito da equipe: entra no saldo e no extrato. */
    @Transactional
    public void credit(UUID userId, long cents, String kind, String reason, UUID refId, String note, UUID createdBy) {
        add(userId, cents);
        jdbc.sql("""
                        insert into billing.wallet_entries (id, user_id, kind, status, amount_cents, reason, ref_id, note,
                                                            created_by, created_at, settled_at)
                        values (:id, :user, :kind, 'posted', :amount, :reason, :ref, :note, :by, :now, :now)
                        """)
                .param("id", UUID.randomUUID()).param("user", userId).param("kind", kind).param("amount", cents)
                .param("reason", reason).param("ref", refId).param("note", note).param("by", createdBy)
                .param("now", now()).update();
        log.info("Saldo: +{} centavos ({}) para userId {}", cents, reason, userId);
    }

    /** Crédito dado pela equipe (cortesia, compensação), até R$ 500 por vez. */
    public void grant(UUID userId, long cents, String note, UUID staffId) {
        if (cents <= 0 || cents > MAX_GRANT_CENTS) {
            throw ApiException.unprocessable("wallet_grant_invalid", "Valor de R$ 0,01 a R$ 500,00.");
        }
        String clean = note == null || note.isBlank() ? null : note.strip();
        if (clean != null && clean.length() > 200) {
            throw ApiException.unprocessable("wallet_grant_invalid", "A anotação passou de 200 caracteres.")
                    .withMessageKey("wallet_grant_invalid.1");
        }
        credit(userId, cents, "grant", "cortesia", null, clean, staffId);
    }

    public List<Entry> entries(UUID userId, int limit) {
        return jdbc.sql("""
                        select id, kind, status, amount_cents, reason, ref_id, note, created_at
                          from billing.wallet_entries where user_id = :user
                         order by created_at desc limit :limit
                        """)
                .param("user", userId).param("limit", limit)
                .query((rs, i) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getLong(4), rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7),
                        rs.getTimestamp(8).toInstant()))
                .list();
    }

    /**
     * O balanço do saldo para o backoffice.
     *
     * @param liabilityCents o que os clientes têm de saldo (dinheiro recebido e ainda não usado: é dívida nossa)
     * @param heldCents      reservado em vídeos em andamento
     * @param topupCents     recargas pagas no período
     * @param bonusCents     bônus dados nas recargas do período
     * @param grantCents     créditos dados pela equipe no período
     * @param chargedCents   vídeos cobrados no período (a receita do uso)
     * @param refundedCents  reservas devolvidas no período (falha ou moderação)
     * @param payers         contas que recarregaram no período
     * @param pendingTopups  Pix gerados e ainda não pagos (no período)
     */
    public record Summary(int days, long liabilityCents, long heldCents, long topupCents, long bonusCents,
                          long grantCents, long chargedCents, long refundedCents, long payers, long pendingTopups) {
    }

    public Summary summary(int days) {
        int window = Math.max(1, Math.min(days, 365));
        Timestamp since = Timestamp.from(Instant.now(clock).minus(Duration.ofDays(window)));
        long liability = jdbc.sql("select coalesce(sum(balance_cents), 0) from billing.wallets").query(Long.class).single();
        Map<String, Object> e = jdbc.sql("""
                        select coalesce(sum(-amount_cents) filter (where kind = 'hold' and status = 'held'), 0),
                               coalesce(sum(amount_cents) filter (where kind = 'topup' and created_at >= :since), 0),
                               coalesce(sum(amount_cents) filter (where kind = 'grant' and reason = 'bonus' and created_at >= :since), 0),
                               coalesce(sum(amount_cents) filter (where kind = 'grant' and reason <> 'bonus' and created_at >= :since), 0),
                               coalesce(sum(-amount_cents) filter (where kind = 'hold' and status = 'captured' and settled_at >= :since), 0),
                               coalesce(sum(-amount_cents) filter (where kind = 'hold' and status = 'released' and settled_at >= :since), 0),
                               count(distinct user_id) filter (where kind = 'topup' and created_at >= :since)
                          from billing.wallet_entries
                        """)
                .param("since", since)
                .query((rs, i) -> Map.<String, Object>of("held", rs.getLong(1), "topup", rs.getLong(2),
                        "bonus", rs.getLong(3), "grant", rs.getLong(4), "charged", rs.getLong(5),
                        "refunded", rs.getLong(6), "payers", rs.getLong(7)))
                .single();
        long pending = jdbc.sql("select count(*) from billing.wallet_topups where status = 'pending' and created_at >= :since")
                .param("since", since).query(Long.class).single();
        return new Summary(window, liability, (long) e.get("held"), (long) e.get("topup"), (long) e.get("bonus"),
                (long) e.get("grant"), (long) e.get("charged"), (long) e.get("refunded"), (long) e.get("payers"),
                pending);
    }

    /** Reservas esquecidas (cena apagada no meio, servidor caiu): o valor volta. */
    @Scheduled(fixedDelay = 900_000, initialDelay = 120_000)
    void releaseStale() {
        List<UUID> stale = jdbc.sql("select id from billing.wallet_entries where status = 'held' and created_at < :before")
                .param("before", Timestamp.from(Instant.now(clock).minus(STALE_HOLD))).query(UUID.class).list();
        stale.forEach(this::release);
        if (!stale.isEmpty()) {
            log.warn("Saldo: {} reservas esquecidas devolvidas", stale.size());
        }
    }

    private void add(UUID userId, long cents) {
        jdbc.sql("""
                        insert into billing.wallets (user_id, balance_cents, updated_at) values (:user, :cents, :now)
                        on conflict (user_id) do update set balance_cents = billing.wallets.balance_cents + :cents,
                                                            updated_at = :now
                        """)
                .param("user", userId).param("cents", cents).param("now", now()).update();
    }

    static String brl(long cents) {
        return String.format(java.util.Locale.forLanguageTag("pt-BR"), "R$ %,.2f", cents / 100.0);
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
