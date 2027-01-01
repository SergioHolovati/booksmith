package com.booksmith.support.internal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * As contas dos clientes para o atendimento (backoffice, 23/12/2026): a lista de todas, com busca, e o resumo de uma.
 * Só leitura, direto no banco como as métricas (os módulos não se chamam para isso).
 *
 * <p>Nunca sai daqui o CPF, a data de nascimento, o telefone nem o texto dos livros: só se o documento foi informado ou
 * conferido, se a conta é de menor de idade e números de uso.
 */
@Component
@Transactional(readOnly = true)
public class AccountDirectory {

    public static final int MAX_PAGE = 100;
    private static final Set<String> PLANS = Set.of("GRATIS", "ESCRITOR", "AUTOR", "AUTOR_PLUS");

    private final JdbcClient jdbc;
    private final String defaultPlan;

    AccountDirectory(JdbcClient jdbc, @Value("${booksmith.billing.default-plan:GRATIS}") String defaultPlan) {
        this.jdbc = jdbc;
        this.defaultPlan = defaultPlan;
    }

    /** Uma linha da lista. {@code plan}: o que vale agora (o concedido não vencido, ou o padrão). */
    public record Row(UUID id, String name, String username, String email, String plan, Instant planExpiresAt,
                      Instant createdAt, Instant lastLoginAt, LocalDate lastWritingDay, long books,
                      boolean emailVerified, String provider, boolean internal, String origin) {
    }

    public record Page(List<Row> accounts, long total, int page, int size) {
    }

    /** Um pedido de suporte da conta, sem a mensagem. */
    public record Ticket(UUID id, String protocol, String category, String status, Instant createdAt) {
    }

    /**
     * O resumo de uma conta. {@code document}: none (não informou), informed ou verified (conferido na Receita);
     * {@code minor}: menor de 18 pela data de nascimento (null sem data).
     */
    public record Detail(Row row, String locale, boolean googleLinked, List<String> mfa, String document,
                         Boolean minor, String termsVersion, Instant termsAcceptedAt, String planSource,
                         String planNote, long chapters, long wordsLast30Days, long credits,
                         String utmCampaign, List<Ticket> tickets) {
    }

    /**
     * @param query  parte do e-mail, do nome ou do nome de usuário (ou o id da conta); vazio = todas
     * @param plan   GRATIS, ESCRITOR, AUTOR ou AUTOR_PLUS; vazio = todos
     * @param sort   recent (cadastro mais novo primeiro) ou access (último acesso)
     */
    public Page list(String query, String plan, String sort, int page, int size) {
        int pageSize = Math.clamp(size, 1, MAX_PAGE);
        int pageNumber = Math.max(page, 0);
        String q = query == null ? "" : query.strip();
        String planFilter = plan != null && PLANS.contains(plan.toUpperCase(Locale.ROOT))
                ? plan.toUpperCase(Locale.ROOT) : "";
        String id = uuid(q).map(UUID::toString).orElse("");
        String where = """
                 where (:q = '' or u.id::text = :id
                        or u.email ilike :like escape '\\' or u.username ilike :like escape '\\'
                        or (coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) ilike :like escape '\\')
                   and (:plan = '' or %s = :plan)
                """.formatted(PLAN_NOW);
        String order = "access".equals(sort)
                ? "u.last_login_at desc nulls last, u.created_at desc"
                : "u.created_at desc";
        long total = jdbc.sql("""
                        select count(*)
                          from identity.users u
                          left join billing.subscriptions s on s.user_id = u.id
                        """ + where)
                .param("q", q).param("id", id).param("like", like(q)).param("plan", planFilter)
                .param("default", defaultPlan)
                .query(Long.class).single();
        List<Row> rows = jdbc.sql(SELECT + where + " order by " + order + " limit :limit offset :offset")
                .param("q", q).param("id", id).param("like", like(q)).param("plan", planFilter)
                .param("default", defaultPlan)
                .param("limit", pageSize).param("offset", (long) pageNumber * pageSize)
                .query((rs, n) -> row(rs))
                .list();
        return new Page(rows, total, pageNumber, pageSize);
    }

    public Optional<Detail> detail(UUID userId) {
        return jdbc.sql(SELECT + " where u.id = :uid")
                .param("uid", userId).param("default", defaultPlan)
                .query((rs, n) -> row(rs))
                .optional()
                .map(row -> detail(row, userId));
    }

    private Detail detail(Row row, UUID userId) {
        return jdbc.sql("""
                        select u.locale, u.google_linked, u.terms_version, u.terms_accepted_at,
                               case when u.document_verified_at is not null then 'verified'
                                    when u.document is not null then 'informed' else 'none' end as document,
                               case when u.birth_date is null then null
                                    else u.birth_date > current_date - interval '18 years' end as minor,
                               s.source as plan_source, s.note as plan_note, o.utm_campaign,
                               (select count(*) from manuscript.chapters c join manuscript.books b on b.id = c.book_id
                                 where b.owner_id = u.id and b.deleted_at is null and c.deleted_at is null) as chapters,
                               (select coalesce(sum(d.words), 0) from manuscript.writing_days d
                                 where d.owner_id = u.id and d.day > current_date - 30 and d.words > 0) as words30,
                               (select coalesce(w.balance, 0) from billing.wallets w where w.user_id = u.id) as credits
                          from identity.users u
                          left join billing.subscriptions s on s.user_id = u.id
                          left join identity.signup_origins o on o.user_id = u.id
                         where u.id = :uid
                        """)
                .param("uid", userId)
                .query((rs, n) -> new Detail(row, rs.getString("locale"), rs.getBoolean("google_linked"),
                        mfa(userId), rs.getString("document"), (Boolean) rs.getObject("minor"),
                        rs.getString("terms_version"), instant(rs, "terms_accepted_at"), rs.getString("plan_source"),
                        rs.getString("plan_note"), rs.getLong("chapters"), rs.getLong("words30"),
                        rs.getLong("credits"), rs.getString("utm_campaign"), tickets(userId)))
                .single();
    }

    private List<String> mfa(UUID userId) {
        return jdbc.sql("""
                        select type from identity.mfa_factors
                         where user_id = :uid and confirmed_at is not null order by type""")
                .param("uid", userId).query(String.class).list();
    }

    private List<Ticket> tickets(UUID userId) {
        return jdbc.sql("""
                        select id, category, status, created_at from support.requests
                         where user_id = :uid order by created_at desc limit 10""")
                .param("uid", userId)
                .query((rs, n) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new Ticket(id, protocol(id), rs.getString("category"), rs.getString("status"),
                            instant(rs, "created_at"));
                })
                .list();
    }

    /** O plano que vale agora: o concedido não vencido, ou o padrão. */
    private static final String PLAN_NOW = """
            (case when s.user_id is not null and (s.expires_at is null or s.expires_at > now())
                  then s.plan else :default end)""";

    private static final String SELECT = """
            select u.id, nullif(trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')), '') as name,
                   u.username, u.email, %s as plan,
                   case when s.expires_at > now() then s.expires_at end as plan_expires_at,
                   u.created_at, u.last_login_at, u.email_verified, u.provider, u.internal,
                   (select max(d.day) from manuscript.writing_days d where d.owner_id = u.id and d.words > 0) as last_day,
                   (select count(*) from manuscript.books b where b.owner_id = u.id and b.deleted_at is null) as books,
                   (select o.utm_source from identity.signup_origins o where o.user_id = u.id) as origin
              from identity.users u
              left join billing.subscriptions s on s.user_id = u.id
            """.formatted(PLAN_NOW);

    private static Row row(ResultSet rs) throws SQLException {
        java.sql.Date lastDay = rs.getDate("last_day");
        return new Row(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("username"),
                rs.getString("email"), rs.getString("plan"), instant(rs, "plan_expires_at"),
                instant(rs, "created_at"), instant(rs, "last_login_at"),
                lastDay == null ? null : lastDay.toLocalDate(), rs.getLong("books"), rs.getBoolean("email_verified"),
                rs.getString("provider"), rs.getBoolean("internal"), rs.getString("origin"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    /** O mesmo protocolo que a pessoa recebe ({@code SupportRequest#protocol}). */
    static String protocol(UUID id) {
        String hex = id.toString().replace("-", "");
        return "BS-" + hex.substring(hex.length() - 8).toUpperCase(Locale.ROOT);
    }

    /** "%texto%" com os curingas do próprio texto escapados. */
    static String like(String query) {
        return "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static Optional<UUID> uuid(String value) {
        try {
            return value.length() == 36 ? Optional.of(UUID.fromString(value)) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
