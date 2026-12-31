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

    private org.springframework.context.ApplicationEventPublisher events;
    private com.booksmith.common.costs.CostLedger costs;
    private double refundAiUsd = 2.0;

    @Autowired(required = false)
    void setEmail(EmailSender email) {
        this.email = email;
    }

    @Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    @Autowired(required = false)
    void setCosts(com.booksmith.common.costs.CostLedger costs) {
        this.costs = costs;
    }

    /** Gasto de IA (dólares, custo nosso) desde o 1º pagamento acima do qual o reembolso vira sinal de abuso. */
    @Autowired(required = false)
    void setRefundAiUsd(@org.springframework.beans.factory.annotation.Value("${booksmith.billing.refund-ai-usd:2.0}")
                        double refundAiUsd) {
        this.refundAiUsd = refundAiUsd;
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
                            Instant canceledAt, String cancelReason, String firstPaymentId, Instant firstPaidAt) {

        public boolean open() {
            return "pending".equals(status) || "active".equals(status);
        }

        /** Até quando dá para pedir o dinheiro de volta (7 dias do 1º pagamento); null = não dá mais. */
        public Instant refundableUntil(Instant now) {
            if (firstPaymentId == null || firstPaidAt == null || cancelReason != null && REFUNDED.contains(cancelReason)) {
                return null;
            }
            Instant until = firstPaidAt.plus(java.time.Duration.ofDays(REFUND_DAYS));
            return until.isAfter(now) ? until : null;
        }
    }

    /** Arrependimento (CDC, art. 49): 7 dias do primeiro pagamento. */
    static final int REFUND_DAYS = 7;
    private static final java.util.Set<String> REFUNDED = java.util.Set.of("regret", "refund");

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

    /**
     * Arrependimento: nos 7 dias do primeiro pagamento, devolve o dinheiro na hora (Pix ou estorno do cartão), encerra
     * a assinatura e a conta volta ao plano padrão, sem perder nada do que criou. É direito da pessoa (CDC, art. 49) e
     * nunca é negado; o segundo reembolso, ou um depois de muito uso de IA, vira sinal para a equipe (conduta).
     *
     * @throws ApiException 422 {@code plan_refund_expired} fora do prazo; 503 se o Asaas recusou
     */
    @Transactional
    public Recurring regret(UUID userId) {
        Instant now = Instant.now(clock);
        Recurring r = current(userId).filter(x -> x.refundableUntil(now) != null).orElseThrow(() ->
                ApiException.unprocessable("plan_refund_expired",
                        "O reembolso automático vale até 7 dias depois do primeiro pagamento. Fale com o suporte."));
        if (gateway == null || !gateway.refund(r.firstPaymentId())) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "plan_refund_unavailable",
                    "Não deu para devolver o pagamento agora. Tente de novo em alguns minutos.");
        }
        if (r.open()) {
            close(r, "regret");
        } else {
            jdbc.sql("update billing.recurring set cancel_reason = 'regret' where id = :id").param("id", r.id()).update();
        }
        plans.subscription(userId).filter(s -> "asaas".equals(s.source())).ifPresent(s -> plans.revoke(userId));
        log.info("Assinatura {}: reembolso por arrependimento", r.id());
        notify(userId, "plan.regret", r.plan().label());
        watchRefund(userId, r);
        return current(userId).orElseThrow();
    }

    /** Segundo reembolso, ou reembolso depois de muita IA no período: sugestão de strike (a equipe decide). */
    private void watchRefund(UUID userId, Recurring r) {
        if (events == null) {
            return;
        }
        int before = jdbc.sql("""
                        select count(*) from billing.recurring
                        where user_id = :user and cancel_reason = 'regret' and id <> :id""")
                .param("user", userId).param("id", r.id()).query(Integer.class).single();
        double spent = costs == null ? 0 : costs.spentBy(userId, r.firstPaidAt());
        String why = before > 0 ? "Reembolso por arrependimento repetido"
                : spent > refundAiUsd ? "Reembolso pedido depois de usar muita inteligência artificial no período"
                : null;
        if (why != null) {
            events.publishEvent(new com.booksmith.common.conduct.ConductSignal(userId,
                    com.booksmith.common.conduct.ConductSignal.Kind.REFUND_ABUSE,
                    why + String.format(java.util.Locale.ROOT, " (IA: US$ %.2f)", spent), "refund:" + r.id()));
        }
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
        return paid(providerId, null, dueDate);
    }

    /** @param paymentId o pagamento (guardado no primeiro, para o reembolso por arrependimento) */
    @Transactional
    public boolean paid(String providerId, String paymentId, LocalDate dueDate) {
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
                            status = case when status = 'pending' then 'active' else status end,
                            first_payment_id = coalesce(first_payment_id, :payment),
                            first_paid_at = coalesce(first_paid_at, :firstAt)
                        where id = :id""")
                .param("until", Timestamp.from(paidUntil)).param("payment", first ? paymentId : null)
                .param("firstAt", first && paymentId != null ? Timestamp.from(Instant.now(clock)) : null)
                .param("id", r.id()).update();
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

    /**
     * Conta banida (conduta): a assinatura é encerrada para não cobrar de novo. O período já pago não é devolvido
     * (termos: encerramento por violação); a pessoa não entra enquanto estiver banida.
     */
    @org.springframework.transaction.event.TransactionalEventListener(
            phase = org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onBan(com.booksmith.common.conduct.AccountBanChanged change) {
        if (!change.banned()) {
            return;
        }
        current(change.userId()).filter(Recurring::open).ifPresent(r -> {
            try {
                close(r, "banned");
                log.info("Assinatura {} encerrada: conta banida", r.id());
            } catch (ApiException e) {
                log.warn("Assinatura {} da conta banida não foi encerrada no Asaas: {}", r.id(), e.getMessage());
            }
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
                instant(rs.getTimestamp("canceled_at")), rs.getString("cancel_reason"),
                rs.getString("first_payment_id"), instant(rs.getTimestamp("first_paid_at")));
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
