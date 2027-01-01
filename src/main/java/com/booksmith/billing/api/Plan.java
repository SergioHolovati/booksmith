package com.booksmith.billing.api;

import java.time.Duration;

/**
 * Os planos e o que cada um libera (§6 do plano de produto). Quem cancela volta ao Grátis e nunca perde o trabalho:
 * os limites só impedem criar mais, nunca apagam nem escondem o que já existe.
 */
public enum Plan {

    GRATIS("Grátis", new PlanLimits(1, 1, 15, 3, Duration.ofDays(7), 0, false, false, 100, 0, 0, false, false, false)),
    ESCRITOR("Escritor", new PlanLimits(PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, 3,
            Duration.ofDays(1), 4, true, false, 1024, 3, 5, true, false, false)),
    AUTOR("Autor", new PlanLimits(PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, 10,
            Duration.ofDays(1), 12, true, true, 5120, 6, 10, true, true, false)),
    /** Tudo do Autor mais o Divulgar e o agente de marketing (01/01/2027). */
    AUTOR_PLUS("Autor+", new PlanLimits(PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, PlanLimits.UNLIMITED, 10,
            Duration.ofDays(1), 12, true, true, 5120, 6, 10, true, true, true));

    private final String label;
    private final PlanLimits limits;

    Plan(String label, PlanLimits limits) {
        this.label = label;
        this.limits = limits;
    }

    public String label() {
        return label;
    }

    public PlanLimits limits() {
        return limits;
    }
}
