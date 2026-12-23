package com.booksmith.billing.internal;

import com.booksmith.billing.api.Plan;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.i18n.AppMessages;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Assinatura automática (11/12/2026). "Assinar" cria a assinatura no Asaas e devolve a fatura do primeiro pagamento;
 * cada pagamento confirmado (webhook) concede o plano até o fim do período pago, mais a tolerância. Atraso não tira
 * nada na hora: o prazo vence sozinho depois da tolerância e a conta volta ao plano padrão, sem perder o que criou.
 * Estorno ou contestação tira o plano e encerra a assinatura. Cancelar pelo app encerra as próximas cobranças e
 * mantém o período já pago.
 */
@Slf4j
@Service
public class RecurringBilling {

    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcClient jdbc;
    private final PlanService plans;
    private final BillingProperties properties;
    private final UserDirectory users;
    private final RecurringGateway gateway;
    private final Clock clock;
    private EmailSender email;

    @Autowired(required = false)
    void setEmail(EmailSender email) {
        this.email = email;
    }

    @Autowired
    RecurringBilling(JdbcClient jdbc, PlanService plans, BillingProperties properties, WalletProperties wallet,
                     UserDirectory users, Clock clock) {
        this(jdbc, plans, properties, users, clock, gatewayFor(properties.checkout(), wallet, jdbc));
    }

    RecurringBilling(JdbcClient jdbc, PlanService plans, BillingProperties properties, UserDirectory users, Clock clock,
                     RecurringGateway gateway) {
        this.jdbc = jdbc;
        this.plans = plans;
        this.properties = properties;
        this.users = users;
        this.clock = clock;
        this.gateway = gateway;
    }

    private static RecurringGateway gatewayFor(BillingProperties.Checkout checkout, WalletProperties wallet,
                                               JdbcClient jdbc) {
        return switch (checkout.provider()) {
            case "asaas" -> wallet.asaas().apiKey() == null || wallet.asaas().apiKey().isBlank()
                    ? null : new AsaasRecurring(new AsaasApi(wallet.asaas(), jdbc));
            case "fake" -> new FakeRecurring();
            default -> null;
        };
    }

    /** Uma assinatura (a aberta, ou a última encerrada). */
    public record Recurring(UUID id, UUID userId, String providerId, String offerKey, Plan plan, boolean founder,
                            String cycle, int cents, String status, String checkoutUrl, Instant paidUntil,
                            Instant canceledAt, String cancelReason) {

        public boolean open() {
            return "pending".equals(status) || "active".equals(status);
        }
    }

    /** A assinatura automática está ligada (com fornecedor configurado) e a venda aberta para esta conta. */
    public boolean available(UUID userId) {
        return properties.checkout().on() && plans.salesOpen(userId) && gateway != null;
    }

    /** Assina a oferta e devolve a fatura do primeiro pagamento (a mesma, se já havia uma esperando pagamento). */
    @Transactional
    public String subscribe(UUID userId, String offerKey) {
        if (!available(userId)) {
            throw ApiException.unprocessable("plan_checkout_off", "A assinatura pelo app ainda não está aberta.");
        }
        Offer offer = plans.offers(userId).stream().filter(o -> o.key().equals(offerKey)).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("plan_offer_invalid", "Escolha um dos planos."));
        if (!users.hasDocument(userId)) {
            throw ApiException.unprocessable("plan_cpf_required", "Para assinar, complete o CPF no seu perfil.");
        }
        if (!users.documentAccepted(userId) || users.age(userId).orElse(0) < properties.checkout().minAge()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "plan_adult_only",
                    "A assinatura é só para maiores de 18 anos com o CPF conferido.");
        }
        UserDirectory.Payer payer = users.payer(userId).orElseThrow(() ->
                ApiException.unprocessable("plan_cpf_required", "Para assinar, complete o CPF no seu perfil."));
        Optional<Recurring> open = current(userId).filter(Recurring::open);
        if (open.isPresent()) {
            Recurring r = open.get();
            if ("active".equals(r.status())) {
                throw ApiException.conflict("plan_already_subscribed",
                        "Você já tem uma assinatura. Para trocar de plano, cancele a atual: o período pago continua valendo.",
                        Map.of());
            }
            if (r.offerKey().equals(offerKey) && r.checkoutUrl() != null) {
                return r.checkoutUrl();
            }
            close(r, "user");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into billing.recurring (id, user_id, provider, offer_key, plan, founder, cycle, cents, status, created_at)
                        values (:id, :user, :provider, :offer, :plan, :founder, :cycle, :cents, 'pending', :at)""")
                .param("id", id).param("user", userId).param("provider", gateway.name()).param("offer", offer.key())
                .param("plan", offer.plan().name()).param("founder", false).param("cycle", offer.cycle())
                .param("cents", offer.cents()).param("at", Timestamp.from(Instant.now(clock)))
                .update();
        RecurringGateway.Checkout checkout = gateway.create(userId, payer, offer, id, LocalDate.now(clock.withZone(BRASILIA)));
        jdbc.sql("update billing.recurring set provider_id = :pid, checkout_url = :url where id = :id")
                .param("pid", checkout.providerId()).param("url", checkout.url()).param("id", id).update();
        log.info("Assinatura {} ({}) aberta para userId {}: {}", id, offer.key(), userId, checkout.providerId());
        return checkout.url();
    }

    /** Cancela pelo app: as próximas cobranças somem e o período já pago continua valendo. */
    @Transactional
    public Recurring cancel(UUID userId) {
        Recurring r = current(userId).filter(Recurring::open).orElseThrow(() ->
                ApiException.notFound("plan_no_subscription", "Você não tem uma assinatura ativa."));
        close(r, "user");
        log.info("Assinatura {} cancelada por userId {}", r.id(), userId);
        return current(userId).orElseThrow();
    }

    /** A assinatura aberta, ou a última encerrada, de quem pergunta. */
    public Optional<Recurring> current(UUID userId) {
        return jdbc.sql("""
                        select * from billing.recurring where user_id = :user
                        order by (status in ('pending', 'active')) desc, created_at desc limit 1""")
                .param("user", userId).query((rs, row) -> map(rs)).optional();
    }

    // ===== Avisos do Asaas (webhook) =====

    /** Pagamento confirmado: concede o plano até o fim do período pago (mais a tolerância). Idempotente. */
    @Transactional
    public boolean paid(String providerId, LocalDate dueDate) {
        Optional<Recurring> found = byProvider(providerId);
        if (found.isEmpty()) {
            log.warn("Pagamento de assinatura desconhecida {}: ignorado", providerId);
            return false;
        }
        Recurring r = found.get();
        LocalDate due = dueDate == null ? LocalDate.now(clock.withZone(BRASILIA)) : dueDate;
        Instant paidUntil = paidUntil(due, r.cycle(), r.paidUntil());
        boolean first = "pending".equals(r.status());
        jdbc.sql("""
                        update billing.recurring set paid_until = :until,
                            status = case when status = 'pending' then 'active' else status end
                        where id = :id""")
                .param("until", Timestamp.from(paidUntil)).param("id", r.id()).update();
        Instant expires = paidUntil.plus(java.time.Duration.ofDays(properties.checkout().graceDays()));
        plans.grant(r.userId(), r.plan(), "asaas", r.founder(), expires,
                "Assinatura " + r.offerKey() + " (" + providerId + ")", null);
        log.info("Assinatura {}: pagamento confirmado, plano {} até {}", r.id(), r.plan(), paidUntil);
        notify(r.userId(), first ? "plan.paid.first" : "plan.paid.renewed", r.plan().label(), day(paidUntil));
        return true;
    }

    /** Cobrança nova de uma renovação: avisa com o link da fatura (o Asaas não manda e-mail por conta própria). */
    public void invoiced(String providerId, LocalDate dueDate, String invoiceUrl) {
        byProvider(providerId).filter(r -> "active".equals(r.status()) && r.paidUntil() != null)
                .ifPresent(r -> notify(r.userId(), "plan.invoice", r.plan().label(),
                        dueDate == null ? "" : dueDate.format(DAY), invoiceUrl == null ? "" : invoiceUrl));
    }

    /** Cobrança vencida: a primeira nunca paga encerra a assinatura; numa renovação, só avisa (vale a tolerância). */
    @Transactional
    public void overdue(String providerId) {
        byProvider(providerId).ifPresent(r -> {
            if ("pending".equals(r.status())) {
                close(r, "unpaid");
                log.info("Assinatura {}: primeiro pagamento não veio, encerrada", r.id());
            } else if ("active".equals(r.status()) && r.paidUntil() != null) {
                Instant until = r.paidUntil().plus(java.time.Duration.ofDays(properties.checkout().graceDays()));
                notify(r.userId(), "plan.overdue", r.plan().label(), day(until));
            }
        });
    }

    /** Estorno ou contestação: tira o plano pago por ela e encerra a assinatura. */
    @Transactional
    public void refunded(String providerId) {
        byProvider(providerId).ifPresent(r -> {
            if (r.open()) {
                close(r, "refund");
            }
            plans.subscription(r.userId()).filter(s -> "asaas".equals(s.source())).ifPresent(s -> plans.revoke(r.userId()));
            log.info("Assinatura {}: estorno ou contestação, plano retirado", r.id());
        });
    }

    /** A assinatura foi apagada no Asaas (pelo painel, por exemplo): fica encerrada aqui também. */
    @Transactional
    public void deletedAtProvider(String providerId) {
        byProvider(providerId).filter(Recurring::open).ifPresent(r -> {
            jdbc.sql("""
                            update billing.recurring set status = 'canceled', canceled_at = :at, cancel_reason = 'provider'
                            where id = :id""")
                    .param("at", Timestamp.from(Instant.now(clock))).param("id", r.id()).update();
            log.info("Assinatura {} apagada no Asaas", r.id());
        });
    }

    // ===== Internos =====

    /**
     * Até quando vale o pagamento da cobrança que venceu em {@code due}: um mês ou um ano depois (início do dia, em
     * Brasília). Nunca encurta o que já estava pago (um aviso repetido ou atrasado não tira dias de ninguém).
     */
    static Instant paidUntil(LocalDate due, String cycle, Instant current) {
        Instant end = (Offer.YEARLY.equals(cycle) ? due.plusYears(1) : due.plusMonths(1)).atStartOfDay(BRASILIA).toInstant();
        return current != null && current.isAfter(end) ? current : end;
    }

    private void close(Recurring r, String reason) {
        if (r.providerId() != null && gateway != null) {
            try {
                gateway.cancel(r.providerId());
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Asaas não cancelou a assinatura {}: {}", r.providerId(), e.getMessage());
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "plan_cancel_unavailable",
                        "Não deu para cancelar agora. Tente de novo em alguns minutos.").causedBy(e);
            }
        }
        jdbc.sql("""
                        update billing.recurring set status = 'canceled', canceled_at = :at, cancel_reason = :reason
                        where id = :id and status in ('pending', 'active')""")
                .param("at", Timestamp.from(Instant.now(clock))).param("reason", reason).param("id", r.id()).update();
    }

    private Optional<Recurring> byProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("select * from billing.recurring where provider_id = :pid")
                .param("pid", providerId).query((rs, row) -> map(rs)).optional();
    }

    private static Recurring map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Recurring(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("provider_id"), rs.getString("offer_key"), Plan.valueOf(rs.getString("plan")),
                rs.getBoolean("founder"), rs.getString("cycle"), rs.getInt("cents"), rs.getString("status"),
                rs.getString("checkout_url"), instant(rs.getTimestamp("paid_until")),
                instant(rs.getTimestamp("canceled_at")), rs.getString("cancel_reason"));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String day(Instant instant) {
        return instant.atZone(BRASILIA).toLocalDate().format(DAY);
    }

    private void notify(UUID userId, String key, Object... args) {
        if (email == null) {
            return;
        }
        try {
            users.email(userId).ifPresent(address -> {
                String locale = users.locale(userId).orElse(null);
                email.sendNotice(address, AppMessages.get(locale, key + ".title"), AppMessages.get(locale, key + ".body", args));
            });
        } catch (RuntimeException e) {
            log.warn("Aviso de assinatura ({}) não saiu para userId {}: {}", key, userId, e.getMessage());
        }
    }
}
