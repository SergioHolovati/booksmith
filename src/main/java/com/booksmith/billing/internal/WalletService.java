package com.booksmith.billing.internal;

import com.booksmith.billing.api.Wallet;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Os créditos pré-pagos (05/12/2026). Os créditos de cada conta ficam em {@code billing.wallets} e só mudam por um
 * {@code update … where balance >= :creditos}, então nunca ficam negativos nem com dois pedidos ao mesmo tempo; cada
 * movimento vai para o extrato ({@code billing.wallet_entries}). Para o cliente, só créditos: nenhum valor em reais do
 * que ele tem.
 */
@Slf4j
@Service
public class WalletService implements Wallet {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    /** Reserva que ninguém resolveu depois disto foi esquecida (o vídeo desiste em 20 min): os créditos voltam. */
    static final Duration STALE_HOLD = Duration.ofHours(3);
    /** Créditos dados pela equipe, por vez. */
    static final long MAX_GRANT = 5_000;

    private final JdbcClient jdbc;
    private final WalletProperties properties;
    private final Clock clock;

    WalletService(JdbcClient jdbc, WalletProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    /** Uma linha do extrato. */
    public record Entry(UUID id, String kind, String status, long credits, String reason, UUID refId, String note,
                        Instant createdAt) {
    }

    /** Um pacote: o preço (centavos, só para pagar), os créditos e o bônus que entra junto. */
    public record Pack(long priceCents, long credits, long bonusCredits) {
    }

    /** Créditos por segundo de vídeo: final e rascunho em 480p. */
    public record Prices(long videoPerSecond, long draftPerSecond) {
    }

    @Override
    public boolean enabled() {
        return properties.enabled();
    }

    @Override
    public long balance(UUID userId) {
        return jdbc.sql("select balance from billing.wallets where user_id = :user").param("user", userId)
                .query(Long.class).optional().orElse(0L);
    }

    @Override
    public long videoCreditsPerSecond(String resolution) {
        return "480p".equals(resolution) ? properties.draftCreditsPerSecond() : properties.videoCreditsPerSecond();
    }

    @Override
    public long videoCredits(String resolution, int seconds, boolean edit) {
        return videoCreditsPerSecond(resolution) * Math.max(0, seconds) * (edit ? 2 : 1);
    }

    public List<Pack> packs() {
        List<Pack> packs = new java.util.ArrayList<>();
        for (int i = 0; i < properties.packs().size(); i++) {
            long cents = properties.packs().get(i);
            long credits = cents * properties.creditsPerReal() / 100;
            packs.add(new Pack(cents, credits, credits * properties.bonus(i) / 100));
        }
        return packs;
    }

    /** Créditos de um pagamento menor que o pacote (sem bônus): o que chegou, na proporção do pacote base. */
    long creditsFor(long cents) {
        return cents * properties.creditsPerReal() / 100;
    }

    public Prices prices() {
        return new Prices(properties.videoCreditsPerSecond(), properties.draftCreditsPerSecond());
    }

    @Override
    @Transactional
    public UUID reserve(UUID userId, long credits, String reason, UUID refId) {
        if (credits <= 0) {
            throw new IllegalArgumentException("a reserva precisa ser positiva");
        }
        int taken = jdbc.sql("""
                        update billing.wallets set balance = balance - :credits, updated_at = :now
                         where user_id = :user and balance >= :credits
                        """)
                .param("credits", credits).param("now", now()).param("user", userId).update();
        if (taken == 0) {
            long balance = balance(userId);
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "wallet_insufficient",
                    "Créditos insuficientes: usa " + credits + " e você tem " + balance + ". Compre mais em Créditos.",
                    Map.of("priceCredits", credits, "balanceCredits", balance));
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into billing.wallet_entries (id, user_id, kind, status, credits, reason, ref_id, created_at)
                        values (:id, :user, 'hold', 'held', :amount, :reason, :ref, :now)
                        """)
                .param("id", id).param("user", userId).param("amount", -credits).param("reason", reason)
                .param("ref", refId).param("now", now()).update();
        log.info("Créditos: reserva {} de {} ({}) para userId {}", id, credits, reason, userId);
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
            log.info("Créditos: reserva {} usada", holdId);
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
                        returning user_id, credits
                        """)
                .param("now", now()).param("id", holdId)
                .query((rs, i) -> new Held(rs.getObject(1, UUID.class), rs.getLong(2))).optional().orElse(null);
        if (held != null) {
            add(held.userId(), -held.amount());
            log.info("Créditos: reserva {} devolvida", holdId);
        }
    }

    /** Pacote pago, bônus ou créditos da equipe: entram na conta e no extrato. */
    @Transactional
    public void credit(UUID userId, long credits, String kind, String reason, UUID refId, String note, UUID createdBy) {
        add(userId, credits);
        jdbc.sql("""
                        insert into billing.wallet_entries (id, user_id, kind, status, credits, reason, ref_id, note,
                                                            created_by, created_at, settled_at)
                        values (:id, :user, :kind, 'posted', :amount, :reason, :ref, :note, :by, :now, :now)
                        """)
                .param("id", UUID.randomUUID()).param("user", userId).param("kind", kind).param("amount", credits)
                .param("reason", reason).param("ref", refId).param("note", note).param("by", createdBy)
                .param("now", now()).update();
        log.info("Créditos: +{} ({}) para userId {}", credits, reason, userId);
    }

    /**
     * Tira créditos de volta (estorno do pagamento): até o que ainda está na conta, nunca deixando o saldo negativo.
     *
     * @return quantos créditos saíram de fato
     */
    @Transactional
    public long takeBack(UUID userId, long credits, String reason, UUID refId) {
        if (credits <= 0) {
            return 0;
        }
        Long taken = jdbc.sql("""
                        update billing.wallets w set balance = w.balance - least(w.balance, :credits), updated_at = :now
                          from billing.wallets old
                         where w.user_id = :user and old.user_id = w.user_id
                        returning least(old.balance, :credits)
                        """)
                .param("credits", credits).param("now", now()).param("user", userId)
                .query(Long.class).optional().orElse(0L);
        if (taken > 0) {
            jdbc.sql("""
                            insert into billing.wallet_entries (id, user_id, kind, status, credits, reason, ref_id, note,
                                                                created_at, settled_at)
                            values (:id, :user, 'refund', 'posted', :amount, :reason, :ref, :note, :now, :now)
                            """)
                    .param("id", UUID.randomUUID()).param("user", userId).param("amount", -taken)
                    .param("reason", reason).param("ref", refId)
                    .param("note", taken < credits ? "faltaram " + (credits - taken) + " créditos já usados" : null)
                    .param("now", now()).update();
        }
        log.info("Créditos: -{} de {} ({}) para userId {}", taken, credits, reason, userId);
        return taken;
    }

    /** Créditos dados pela equipe (cortesia, compensação), até 5.000 por vez. */
    public void grant(UUID userId, long credits, String note, UUID staffId) {
        if (credits <= 0 || credits > MAX_GRANT) {
            throw ApiException.unprocessable("wallet_grant_invalid", "De 1 a 5.000 créditos por vez.");
        }
        String clean = note == null || note.isBlank() ? null : note.strip();
        if (clean != null && clean.length() > 200) {
            throw ApiException.unprocessable("wallet_grant_invalid", "A anotação passou de 200 caracteres.")
                    .withMessageKey("wallet_grant_invalid.1");
        }
        credit(userId, credits, "grant", "cortesia", null, clean, staffId);
    }

    public List<Entry> entries(UUID userId, int limit) {
        return jdbc.sql("""
                        select id, kind, status, credits, reason, ref_id, note, created_at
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
     * O balanço dos créditos para o backoffice.
     *
     * @param outstandingCredits créditos que os clientes têm e ainda não usaram (pagos e não entregues: é dívida nossa)
     * @param heldCredits        reservados em vídeos em andamento
     * @param revenueCents       pacotes pagos no período, em centavos (o dinheiro que entrou)
     * @param soldCredits        créditos dos pacotes pagos no período
     * @param bonusCredits       bônus dados nos pacotes do período
     * @param grantCredits       créditos dados pela equipe no período
     * @param usedCredits        créditos usados em vídeos prontos no período
     * @param refundedCredits    reservas devolvidas no período (falha ou moderação)
     * @param payers             contas que compraram no período
     * @param pendingTopups      Pix gerados e ainda não pagos (no período)
     */
    public record Summary(int days, long outstandingCredits, long heldCredits, long revenueCents, long soldCredits,
                          long bonusCredits, long grantCredits, long usedCredits, long refundedCredits, long payers,
                          long pendingTopups) {
    }

    public Summary summary(int days) {
        int window = Math.max(1, Math.min(days, 365));
        Timestamp since = Timestamp.from(Instant.now(clock).minus(Duration.ofDays(window)));
        long outstanding = jdbc.sql("select coalesce(sum(balance), 0) from billing.wallets").query(Long.class).single();
        long[] e = jdbc.sql("""
                        select coalesce(sum(-credits) filter (where kind = 'hold' and status = 'held'), 0),
                               coalesce(sum(credits) filter (where kind = 'topup' and created_at >= :since), 0),
                               coalesce(sum(credits) filter (where kind = 'grant' and reason = 'bonus' and created_at >= :since), 0),
                               coalesce(sum(credits) filter (where kind = 'grant' and reason <> 'bonus' and created_at >= :since), 0),
                               coalesce(sum(-credits) filter (where kind = 'hold' and status = 'captured' and settled_at >= :since), 0),
                               coalesce(sum(-credits) filter (where kind = 'hold' and status = 'released' and settled_at >= :since), 0),
                               count(distinct user_id) filter (where kind = 'topup' and created_at >= :since)
                          from billing.wallet_entries
                        """)
                .param("since", since)
                .query((rs, i) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getLong(6), rs.getLong(7)})
                .single();
        long[] t = jdbc.sql("""
                        select coalesce(sum(amount_cents) filter (where status = 'paid' and paid_at >= :since), 0),
                               count(*) filter (where status = 'pending' and created_at >= :since)
                          from billing.wallet_topups
                        """)
                .param("since", since).query((rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        return new Summary(window, outstanding, e[0], t[0], e[1], e[2], e[3], e[4], e[5], e[6], t[1]);
    }

    /** Reservas esquecidas (cena apagada no meio, servidor caiu): o valor volta. */
    @Scheduled(fixedDelay = 900_000, initialDelay = 120_000)
    void releaseStale() {
        RunAlone.run(runAlone, "creditos-reservas-velhas", Duration.ofMinutes(10), this::releaseStaleHere);
    }

    private void releaseStaleHere() {
        List<UUID> stale = jdbc.sql("select id from billing.wallet_entries where status = 'held' and created_at < :before")
                .param("before", Timestamp.from(Instant.now(clock).minus(STALE_HOLD))).query(UUID.class).list();
        stale.forEach(this::release);
        if (!stale.isEmpty()) {
            log.warn("Créditos: {} reservas esquecidas devolvidas", stale.size());
        }
    }

    private void add(UUID userId, long credits) {
        jdbc.sql("""
                        insert into billing.wallets (user_id, balance, updated_at) values (:user, :credits, :now)
                        on conflict (user_id) do update set balance = billing.wallets.balance + :credits,
                                                            updated_at = :now
                        """)
                .param("user", userId).param("credits", credits).param("now", now()).update();
    }

    /** "1.250" (pt) ou "1,250" (en): só o número, sem moeda. */
    static String count(long credits, String locale) {
        return String.format(locale != null && locale.startsWith("en") ? java.util.Locale.US
                : java.util.Locale.forLanguageTag("pt-BR"), "%,d", credits);
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
