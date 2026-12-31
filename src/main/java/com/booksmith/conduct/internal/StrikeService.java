package com.booksmith.conduct.internal;

import com.booksmith.common.conduct.ConductSignal;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.i18n.AppMessages;
import com.booksmith.identity.api.AccountBans;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Strikes: o sistema sugere (a partir dos sinais), a equipe confirma, descarta ou tira. Confirmado, o strike vale
 * {@link ConductProperties#strikeMonths()} meses e a pessoa recebe um aviso com o motivo. Ao chegar a
 * {@link ConductProperties#banAt()} strikes ativos, a conta é banida (congelada, sem apagar nada). Tirar um strike não
 * desbane sozinho: desbanir é uma decisão à parte da equipe.
 */
@Slf4j
@Service
public class StrikeService {

    /** Motivo curto (o que a pessoa lê) e anotação interna. */
    static final int REASON_MAX = 300;

    private final JdbcClient jdbc;
    private final AccountBans bans;
    private final UserDirectory users;
    private final ConductProperties properties;
    private final Clock clock;
    private EmailSender email;

    StrikeService(JdbcClient jdbc, AccountBans bans, UserDirectory users, ConductProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.bans = bans;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setEmail(EmailSender email) {
        this.email = email;
    }

    /**
     * Um strike (sugerido ou decidido).
     *
     * @param status suggested, active, dismissed ou removed
     */
    public record Strike(UUID id, UUID userId, String kind, String reason, String ref, String status,
                         String suggestedBy, Instant createdAt, Instant decidedAt, UUID decidedBy, Instant expiresAt,
                         String note) {

        public boolean activeAt(Instant now) {
            return "active".equals(status) && expiresAt != null && expiresAt.isAfter(now);
        }
    }

    /** A situação de uma conta: os strikes (os mais novos primeiro), quantos valem agora e o banimento. */
    public record Standing(UUID userId, String email, List<Strike> strikes, int active, int banAt,
                           AccountBans.Ban ban) {
    }

    /** Uma sugestão na fila, com o e-mail da conta e quantos strikes ela já tem valendo. */
    public record Suggestion(Strike strike, String email, int active, boolean banned) {
    }

    // ===== Sinais (sistema) =====

    /** Vira sugestão; o mesmo sinal (mesmo tipo e origem) só entra uma vez. Nunca lança. */
    public void suggest(ConductSignal signal) {
        if (signal == null || signal.userId() == null || signal.kind() == null) {
            return;
        }
        try {
            jdbc.sql("""
                            insert into conduct.strikes (id, user_id, kind, reason, ref, status, suggested_by, created_at)
                            values (:id, :user, :kind, :reason, :ref, 'suggested', 'system', :at)
                            on conflict do nothing""")
                    .param("id", UUID.randomUUID()).param("user", signal.userId()).param("kind", kind(signal.kind()))
                    .param("reason", clip(signal.reason() == null || signal.reason().isBlank()
                            ? "Violação das regras de uso" : signal.reason()))
                    .param("ref", signal.ref() == null || signal.ref().isBlank() ? null : clip(signal.ref()))
                    .param("at", Timestamp.from(now())).update();
            log.info("Conduta: sugestão de strike ({}) para userId {}", signal.kind(), signal.userId());
        } catch (RuntimeException e) {
            log.warn("Conduta: sinal ({}) não virou sugestão: {}", signal.kind(), e.getMessage());
        }
    }

    // ===== Equipe =====

    /** A fila: sugestões esperando decisão, as mais antigas primeiro. */
    public List<Suggestion> suggestions(int limit) {
        Instant now = now();
        return jdbc.sql("select * from conduct.strikes where status = 'suggested' order by created_at limit :limit")
                .param("limit", Math.clamp(limit, 1, 500)).query((rs, row) -> map(rs)).list().stream()
                .map(s -> new Suggestion(s, users.email(s.userId()).orElse(null), active(s.userId(), now),
                        bans.banned(s.userId())))
                .toList();
    }

    public Standing standing(UUID userId) {
        List<Strike> strikes = jdbc.sql("select * from conduct.strikes where user_id = :user order by created_at desc")
                .param("user", userId).query((rs, row) -> map(rs)).list();
        Instant now = now();
        int active = (int) strikes.stream().filter(s -> s.activeAt(now)).count();
        return new Standing(userId, users.email(userId).orElse(null), strikes, active, properties.banAt(),
                bans.ban(userId).orElse(null));
    }

    /**
     * Confirma a sugestão: o strike passa a valer, a pessoa é avisada e, com strikes suficientes, a conta é banida.
     *
     * @param reason o motivo que a pessoa lê (null = o da sugestão)
     */
    @Transactional
    public Standing confirm(UUID strikeId, String reason, String note, UUID staffId) {
        Strike s = find(strikeId).filter(x -> "suggested".equals(x.status())).orElseThrow(() ->
                ApiException.notFound("strike_not_pending", "Essa sugestão já foi decidida ou não existe."));
        String why = reason == null || reason.isBlank() ? s.reason() : clip(reason);
        jdbc.sql("""
                        update conduct.strikes set status = 'active', reason = :reason, note = :note, decided_at = :at,
                            decided_by = :staff, expires_at = :expires
                        where id = :id and status = 'suggested'""")
                .param("reason", why).param("note", noteOf(note)).param("at", Timestamp.from(now()))
                .param("staff", staffId).param("expires", Timestamp.from(expiry())).param("id", strikeId).update();
        return afterStrike(s.userId(), why);
    }

    /** A equipe dá um strike direto (sem sugestão), com o motivo que a pessoa vai ler. */
    @Transactional
    public Standing give(UUID userId, ConductSignal.Kind kind, String reason, String note, UUID staffId) {
        if (reason == null || reason.isBlank()) {
            throw ApiException.unprocessable("strike_reason_required", "Escreva o motivo: a pessoa vai ler.");
        }
        jdbc.sql("""
                        insert into conduct.strikes (id, user_id, kind, reason, status, suggested_by, created_at,
                                                     decided_at, decided_by, expires_at, note)
                        values (:id, :user, :kind, :reason, 'active', 'staff', :at, :at, :staff, :expires, :note)""")
                .param("id", UUID.randomUUID()).param("user", userId)
                .param("kind", kind(kind == null ? ConductSignal.Kind.OTHER : kind)).param("reason", clip(reason))
                .param("at", Timestamp.from(now())).param("staff", staffId).param("expires", Timestamp.from(expiry()))
                .param("note", noteOf(note)).update();
        return afterStrike(userId, clip(reason));
    }

    /** A sugestão não procede. */
    @Transactional
    public void dismiss(UUID strikeId, String note, UUID staffId) {
        if (jdbc.sql("""
                        update conduct.strikes set status = 'dismissed', note = :note, decided_at = :at, decided_by = :staff
                        where id = :id and status = 'suggested'""")
                .param("note", noteOf(note)).param("at", Timestamp.from(now())).param("staff", staffId)
                .param("id", strikeId).update() == 0) {
            throw ApiException.notFound("strike_not_pending", "Essa sugestão já foi decidida ou não existe.");
        }
    }

    /** Tira um strike que estava valendo (contestação aceita, erro). Não desbane sozinho. */
    @Transactional
    public Standing remove(UUID strikeId, String note, UUID staffId) {
        Strike s = find(strikeId).filter(x -> "active".equals(x.status())).orElseThrow(() ->
                ApiException.notFound("strike_not_active", "Esse strike não está valendo."));
        jdbc.sql("""
                        update conduct.strikes set status = 'removed', note = :note, decided_at = :at, decided_by = :staff
                        where id = :id""")
                .param("note", noteOf(note)).param("at", Timestamp.from(now())).param("staff", staffId)
                .param("id", strikeId).update();
        return standing(s.userId());
    }

    /** Bane direto (caso grave), com o motivo que a pessoa lê ao tentar entrar. */
    public Standing ban(UUID userId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw ApiException.unprocessable("strike_reason_required", "Escreva o motivo: a pessoa vai ler.");
        }
        banAndTell(userId, clip(reason));
        return standing(userId);
    }

    public Standing unban(UUID userId) {
        bans.unban(userId);
        return standing(userId);
    }

    // ===== Internos =====

    private Standing afterStrike(UUID userId, String reason) {
        Standing standing = standing(userId);
        log.warn("Conduta: strike confirmado para userId {} ({} de {})", userId, standing.active(), properties.banAt());
        if (standing.active() >= properties.banAt() && standing.ban() == null) {
            banAndTell(userId, reason);
            return standing(userId);
        }
        tell(userId, "conduct.strike", reason, standing.active(), properties.banAt(), properties.strikeMonths());
        return standing;
    }

    private void banAndTell(UUID userId, String reason) {
        if (bans.banned(userId)) {
            return;
        }
        bans.banAccount(userId, reason);
        tell(userId, "conduct.banned", reason);
    }

    int active(UUID userId, Instant now) {
        return jdbc.sql("""
                        select count(*) from conduct.strikes
                        where user_id = :user and status = 'active' and expires_at > :now""")
                .param("user", userId).param("now", Timestamp.from(now)).query(Integer.class).single();
    }

    private Optional<Strike> find(UUID id) {
        return jdbc.sql("select * from conduct.strikes where id = :id").param("id", id)
                .query((rs, row) -> map(rs)).optional();
    }

    private Instant now() {
        return Instant.now(clock);
    }

    private Instant expiry() {
        return now().atOffset(ZoneOffset.UTC).plusMonths(properties.strikeMonths()).toInstant();
    }

    static String kind(ConductSignal.Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    private static String clip(String text) {
        String t = text.strip();
        return t.length() > REASON_MAX ? t.substring(0, REASON_MAX) : t;
    }

    private static String noteOf(String note) {
        return note == null || note.isBlank() ? null : clip(note);
    }

    private void tell(UUID userId, String key, Object... args) {
        if (email == null) {
            return;
        }
        try {
            users.email(userId).ifPresent(address -> {
                String locale = users.locale(userId).orElse(null);
                email.sendNotice(address, AppMessages.get(locale, key + ".title"), AppMessages.get(locale, key + ".body", args));
            });
        } catch (RuntimeException e) {
            log.warn("Aviso de conduta ({}) não saiu para userId {}: {}", key, userId, e.getMessage());
        }
    }

    private static Strike map(ResultSet rs) throws SQLException {
        return new Strike(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("kind"),
                rs.getString("reason"), rs.getString("ref"), rs.getString("status"), rs.getString("suggested_by"),
                rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("decided_at")),
                rs.getObject("decided_by", UUID.class), instant(rs.getTimestamp("expires_at")), rs.getString("note"));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
