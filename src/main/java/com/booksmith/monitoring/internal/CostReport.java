package com.booksmith.monitoring.internal;

import com.booksmith.common.costs.BalanceSource;
import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A aba Custos do backoffice: quanto a operação está custando agora. Soma o livro-caixa dos fornecedores
 * ({@code ops.cost_events}: Claude, FLUX e fal.ai, lançados na hora de cada uso), os custos fixos do mês e o saldo
 * que sobra em cada fornecedor pré-pago. Os dias são os de Brasília. O que sai da chave da fal.ai do próprio autor
 * aparece à parte: não é custo do Booksmith.
 */
@Component
public class CostReport {

    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    static final int MAX_NAME = 80;
    static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final List<BalanceSource> balances;
    private final UserDirectory users;
    private final Clock clock;

    CostReport(JdbcClient jdbc, List<BalanceSource> balances, UserDirectory users, Clock clock) {
        this.jdbc = jdbc;
        this.balances = balances;
        this.users = users;
        this.clock = clock;
    }

    /** Custo variável (nosso) e o que os autores pagaram com a própria chave, em dólar. */
    public record Period(BigDecimal usd, BigDecimal authorsUsd) {
    }

    /** Um fornecedor no mês: total, quantidade e chamadas. */
    public record Line(String provider, String item, String kind, BigDecimal usd, BigDecimal quantity, String unit,
                       long uses) {
    }

    public record Day(LocalDate day, BigDecimal anthropic, BigDecimal bfl, BigDecimal fal) {
    }

    /** {@code email}: para a equipe achar a conta; nunca sai do backoffice. */
    public record Author(UUID userId, String email, BigDecimal usd, long uses) {
    }

    public record FixedCost(UUID id, String name, BigDecimal amount, String currency, boolean active,
                            BigDecimal monthlyUsd) {
    }

    /**
     * @param variableUsd  o variável do mês até agora
     * @param fixedUsd     os fixos do mês inteiro
     * @param projectedUsd o mês inteiro no ritmo de agora (variável por dia × dias do mês + fixos)
     */
    public record Month(LocalDate start, int daysElapsed, int daysInMonth, BigDecimal variableUsd,
                        BigDecimal fixedUsd, BigDecimal projectedUsd) {
    }

    public record Report(Instant generatedAt, BigDecimal usdBrl, Period today, Period last7, Period monthToDate,
                         Period last30, Month month, List<Line> lines, List<Day> days, List<Author> authors,
                         List<FixedCost> fixed, List<BalanceSource.Balance> balances) {
    }

    @Transactional(readOnly = true)
    public Report report() {
        Instant now = Instant.now(clock);
        ZonedDateTime local = now.atZone(ZONE);
        Instant today = local.toLocalDate().atStartOfDay(ZONE).toInstant();
        LocalDate monthStart = local.toLocalDate().withDayOfMonth(1);
        Instant month = monthStart.atStartOfDay(ZONE).toInstant();
        BigDecimal rate = rate();
        List<FixedCost> fixed = fixed(rate);
        BigDecimal fixedUsd = fixed.stream().filter(FixedCost::active).map(FixedCost::monthlyUsd)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Period mtd = period(month);
        int elapsed = local.getDayOfMonth();
        int length = monthStart.lengthOfMonth();
        BigDecimal projected = mtd.usd().multiply(BigDecimal.valueOf(length))
                .divide(BigDecimal.valueOf(elapsed), 2, RoundingMode.HALF_UP).add(fixedUsd);
        Month summary = new Month(monthStart, elapsed, length, mtd.usd(), fixedUsd.setScale(2, RoundingMode.HALF_UP),
                projected);
        return new Report(now, rate, period(today), period(now.minusSeconds(7 * 86_400L)), mtd,
                period(now.minusSeconds(30 * 86_400L)), summary, lines(month), days(month), authors(month), fixed,
                balances.stream().map(BalanceSource::balance).toList());
    }

    Period period(Instant from) {
        return jdbc.sql("""
                        select coalesce(sum(usd) filter (where not paid_by_author), 0) as ours,
                               coalesce(sum(usd) filter (where paid_by_author), 0) as authors
                          from ops.cost_events where created_at >= :from
                        """)
                .param("from", Timestamp.from(from))
                .query((rs, i) -> new Period(money(rs.getBigDecimal("ours")), money(rs.getBigDecimal("authors"))))
                .single();
    }

    List<Line> lines(Instant from) {
        return jdbc.sql("""
                        select provider, item, coalesce(kind, '') as kind, sum(usd) as usd, sum(quantity) as quantity,
                               min(unit) as unit, count(*) as uses
                          from ops.cost_events where created_at >= :from and not paid_by_author
                         group by provider, item, kind
                         order by sum(usd) desc
                        """)
                .param("from", Timestamp.from(from))
                .query((rs, i) -> new Line(rs.getString("provider"), rs.getString("item"), rs.getString("kind"),
                        money(rs.getBigDecimal("usd")), rs.getBigDecimal("quantity"), rs.getString("unit"),
                        rs.getLong("uses")))
                .list();
    }

    List<Day> days(Instant from) {
        Map<LocalDate, BigDecimal[]> byDay = new LinkedHashMap<>();
        jdbc.sql("""
                        select (created_at at time zone 'America/Sao_Paulo')::date as day, provider, sum(usd) as usd
                          from ops.cost_events where created_at >= :from and not paid_by_author
                         group by 1, 2 order by 1
                        """)
                .param("from", Timestamp.from(from))
                .query(rs -> {
                    BigDecimal[] row = byDay.computeIfAbsent(rs.getObject("day", LocalDate.class),
                            d -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                    int column = switch (rs.getString("provider")) {
                        case "anthropic" -> 0;
                        case "bfl" -> 1;
                        default -> 2;
                    };
                    row[column] = row[column].add(rs.getBigDecimal("usd"));
                });
        List<Day> days = new ArrayList<>();
        byDay.forEach((day, row) -> days.add(new Day(day, money(row[0]), money(row[1]), money(row[2]))));
        return days;
    }

    List<Author> authors(Instant from) {
        return jdbc.sql("""
                        select user_id, sum(usd) as usd, count(*) as uses
                          from ops.cost_events
                         where created_at >= :from and not paid_by_author and user_id is not null
                         group by user_id order by sum(usd) desc limit 10
                        """)
                .param("from", Timestamp.from(from))
                .query((rs, i) -> {
                    UUID id = rs.getObject("user_id", UUID.class);
                    return new Author(id, users.email(id).orElse(null), money(rs.getBigDecimal("usd")),
                            rs.getLong("uses"));
                })
                .list();
    }

    List<FixedCost> fixed(BigDecimal rate) {
        return jdbc.sql("select id, name, amount, currency, active from ops.fixed_costs order by active desc, name")
                .query((rs, i) -> {
                    BigDecimal amount = rs.getBigDecimal("amount");
                    String currency = rs.getString("currency");
                    BigDecimal usd = "USD".equals(currency) ? amount : amount.divide(rate, 2, RoundingMode.HALF_UP);
                    return new FixedCost(rs.getObject("id", UUID.class), rs.getString("name"), amount, currency,
                            rs.getBoolean("active"), usd);
                })
                .list();
    }

    BigDecimal rate() {
        return jdbc.sql("select usd_brl from ops.cost_settings where id = 1").query(BigDecimal.class).optional()
                .orElse(new BigDecimal("5.40"));
    }

    @Transactional
    public FixedCost addFixed(String name, BigDecimal amount, String currency) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into ops.fixed_costs (id, name, amount, currency) values (:id, :name, :amount, :currency)")
                .param("id", id).param("name", name(name)).param("amount", amount(amount))
                .param("currency", currency(currency)).update();
        return find(id);
    }

    @Transactional
    public FixedCost updateFixed(UUID id, String name, BigDecimal amount, String currency, boolean active) {
        int changed = jdbc.sql("""
                        update ops.fixed_costs set name = :name, amount = :amount, currency = :currency,
                               active = :active, updated_at = :now
                         where id = :id
                        """)
                .param("id", id).param("name", name(name)).param("amount", amount(amount))
                .param("currency", currency(currency)).param("active", active)
                .param("now", Timestamp.from(Instant.now(clock))).update();
        if (changed == 0) {
            throw ApiException.notFound("fixed_cost_not_found", "Custo fixo não encontrado.");
        }
        return find(id);
    }

    @Transactional
    public void removeFixed(UUID id) {
        if (jdbc.sql("delete from ops.fixed_costs where id = :id").param("id", id).update() == 0) {
            throw ApiException.notFound("fixed_cost_not_found", "Custo fixo não encontrado.");
        }
    }

    @Transactional
    public BigDecimal setRate(BigDecimal usdBrl) {
        if (usdBrl == null || usdBrl.compareTo(BigDecimal.ONE) < 0 || usdBrl.compareTo(BigDecimal.valueOf(50)) > 0) {
            throw ApiException.unprocessable("cost_rate_invalid", "Informe a cotação do dólar em reais (ex.: 5,40).");
        }
        jdbc.sql("update ops.cost_settings set usd_brl = :rate, updated_at = :now where id = 1")
                .param("rate", usdBrl.setScale(4, RoundingMode.HALF_UP))
                .param("now", Timestamp.from(Instant.now(clock))).update();
        return rate();
    }

    private FixedCost find(UUID id) {
        BigDecimal rate = rate();
        return fixed(rate).stream().filter(f -> f.id().equals(id)).findFirst()
                .orElseThrow(() -> ApiException.notFound("fixed_cost_not_found", "Custo fixo não encontrado."));
    }

    static String name(String name) {
        String text = name == null ? "" : name.strip();
        if (text.isEmpty() || text.length() > MAX_NAME) {
            throw ApiException.unprocessable("fixed_cost_invalid", "Dê um nome ao custo (até %d letras).".formatted(MAX_NAME)).withMessageKey("fixed_cost_invalid.1").withArgs(MAX_NAME);
        }
        return text;
    }

    static BigDecimal amount(BigDecimal amount) {
        if (amount == null || amount.signum() < 0 || amount.compareTo(MAX_AMOUNT) >= 0) {
            throw ApiException.unprocessable("fixed_cost_invalid", "Informe o valor do mês (zero ou mais).").withMessageKey("fixed_cost_invalid.3");
        }
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    static String currency(String currency) {
        if (!"BRL".equals(currency) && !"USD".equals(currency)) {
            throw ApiException.unprocessable("fixed_cost_invalid", "Escolha a moeda: BRL ou USD.").withMessageKey("fixed_cost_invalid.2");
        }
        return currency;
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP);
    }
}
