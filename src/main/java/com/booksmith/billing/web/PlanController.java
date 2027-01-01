package com.booksmith.billing.web;

import com.booksmith.billing.api.Plan;
import com.booksmith.billing.api.PlanLimits;
import com.booksmith.billing.internal.Offer;
import com.booksmith.billing.internal.PlanService;
import com.booksmith.billing.internal.RecurringBilling;
import com.booksmith.identity.api.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/** "Meu plano": o plano da conta, até quando vale, o que ele libera e a tabela dos planos para comparar. */
@RestController
@RequestMapping("/api/v1/me/plan")
@RequiredArgsConstructor
class PlanController {

    private final PlanService plans;
    private final RecurringBilling recurring;
    private final CurrentUser currentUser;
    private final java.time.Clock clock;

    /** {@code -1} nos limites = sem limite. */
    record LimitsView(int books, int universes, int charactersPerUniverse, int aiUses, long aiWindowHours,
                      int illustrationsPerWeek, boolean epub, boolean print, boolean writerTools,
                      boolean aiCover, boolean marketing) {

        static LimitsView of(PlanLimits l) {
            return new LimitsView(open(l.books()), open(l.universes()), open(l.charactersPerUniverse()), l.aiUses(),
                    l.aiWindow().toHours(), l.illustrationsPerWeek(), l.epub(), l.print(), l.writerTools(),
                    l.aiCover(), l.marketing());
        }

        private static int open(int value) {
            return value == PlanLimits.UNLIMITED ? -1 : value;
        }
    }

    record PlanView(String plan, String label, LimitsView limits) {
    }

    /**
     * A assinatura automática de quem pergunta.
     *
     * @param status      pending (esperando o 1º pagamento), active ou canceled
     * @param checkoutUrl a fatura do 1º pagamento, enquanto pending
     * @param paidUntil   fim do período pago (cancelada, o plano vale até aqui, mais a tolerância)
     * @param refundableUntil até quando "Cancelar e receber o dinheiro de volta" vale (7 dias do 1º pagamento); null
     *                    = não vale mais
     * @param cancelReason user, regret (reembolso por arrependimento), refund, unpaid, provider, banned
     */
    record RecurringView(String offer, String plan, String cycle, String price, String status, String checkoutUrl,
                         Instant paidUntil, Instant canceledAt, Instant refundableUntil, String cancelReason) {

        static RecurringView of(RecurringBilling.Recurring r, List<Offer> offers, Instant now) {
            String price = offers.stream().filter(o -> o.key().equals(r.offerKey())).map(Offer::price).findFirst()
                    .orElse(null);
            return new RecurringView(r.offerKey(), r.plan().name(), r.cycle(), price, r.status(),
                    "pending".equals(r.status()) ? r.checkoutUrl() : null, r.paidUntil(), r.canceledAt(),
                    r.refundableUntil(now), r.cancelReason());
        }
    }

    /**
     * @param source    courtesy, founder, asaas; null = o plano padrão
     * @param expiresAt null = sem prazo
     * @param checkout  a assinatura pelo app está ligada: "Assinar" chama {@code POST /subscribe} (senão, o link)
     * @param salesOpen false: os planos pagos aparecem como indisponíveis
     * @param recurring a assinatura automática (a aberta, ou a última encerrada); null = nunca assinou pelo app
     */
    record MyPlan(String plan, String label, String source, boolean founder, Instant expiresAt, LimitsView limits,
                  List<PlanView> plans, List<Offer> offers, boolean checkout, boolean salesOpen,
                  RecurringView recurring) {
    }

    record SubscribeRequest(@NotBlank @Size(max = 40) String offer) {
    }

    /** @param url a fatura do Asaas, onde a pessoa paga (Pix, cartão ou boleto) */
    record SubscribeResponse(String url) {
    }

    @GetMapping
    MyPlan mine() {
        var userId = currentUser.id();
        Plan plan = plans.plan(userId);
        var subscription = plans.subscription(userId)
                .filter(s -> s.plan() == plan && (s.expiresAt() == null || s.expiresAt().isAfter(Instant.now(clock))));
        return new MyPlan(plan.name(), plan.label(), subscription.map(PlanService.Subscription::source).orElse(null),
                subscription.map(PlanService.Subscription::founder).orElse(false),
                subscription.map(PlanService.Subscription::expiresAt).orElse(null), LimitsView.of(plan.limits()),
                Arrays.stream(Plan.values()).map(p -> new PlanView(p.name(), p.label(), LimitsView.of(p.limits()))).toList(),
                plans.offers(userId), recurring.available(userId), plans.salesOpen(userId),
                recurring.current(userId).map(r -> RecurringView.of(r, plans.offers(userId), Instant.now(clock)))
                        .orElse(null));
    }

    /** Assina a oferta: devolve a fatura do 1º pagamento; o plano entra quando o Asaas avisa que foi pago. */
    @PostMapping("/subscribe")
    SubscribeResponse subscribe(@Valid @RequestBody SubscribeRequest request) {
        return new SubscribeResponse(recurring.subscribe(currentUser.id(), request.offer()));
    }

    /**
     * Arrependimento: nos 7 dias do primeiro pagamento, cancela e devolve o dinheiro na hora; a conta volta ao plano
     * padrão sem perder nada.
     */
    @PostMapping("/refund")
    MyPlan refund() {
        recurring.regret(currentUser.id());
        return mine();
    }

    /** Cancela a assinatura: as próximas cobranças somem; o período já pago continua valendo. */
    @PostMapping("/cancel")
    MyPlan cancel() {
        recurring.cancel(currentUser.id());
        return mine();
    }
}
