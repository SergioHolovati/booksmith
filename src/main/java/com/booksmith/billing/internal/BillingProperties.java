package com.booksmith.billing.internal;

import com.booksmith.billing.api.Plan;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;
import java.util.UUID;

/**
 * @param defaultPlan o plano de quem não tem um concedido: {@code AUTOR} durante o beta (ninguém perde nada do que já
 *                    usa); {@code GRATIS} quando o cadastro abrir ao público
 * @param plansUrl    para onde o app manda quem bate num limite ("Ver planos"): a tela Meu plano
 * @param offers      os links de pagamento do Asaas de cada oferta exibida; vazio = a oferta não aparece
 * @param checkout    a assinatura automática (11/12/2026): ligada, "Assinar" cria a assinatura no Asaas e o
 *                    pagamento libera o plano sozinho; desligada, valem os links acima e a concessão no backoffice
 * @param salesOpen   false (lançamento, 11/12/2026): os planos pagos aparecem como indisponíveis, sem link nem
 *                    "Assinar"; true abre a venda
 * @param openFor     contas (ids) que já compram com a venda fechada: o dono e quem testa o pagamento de verdade
 */
@ConfigurationProperties("booksmith.billing")
public record BillingProperties(Plan defaultPlan, String plansUrl, Offers offers, Checkout checkout, boolean salesOpen,
                                Set<UUID> openFor) {

    public BillingProperties {
        defaultPlan = defaultPlan == null ? Plan.GRATIS : defaultPlan;
        plansUrl = plansUrl == null || plansUrl.isBlank() ? "/plano" : plansUrl;
        offers = offers == null ? new Offers(null, null, null, null, null, null) : offers;
        checkout = checkout == null ? new Checkout(null, 0, 0) : checkout;
        openFor = openFor == null ? Set.of() : Set.copyOf(openFor);
    }

    /**
     * @param provider  {@code asaas}, {@code fake} (local: o webhook de teste confirma) ou {@code off}
     * @param graceDays dias de tolerância depois do vencimento antes de o plano voltar ao padrão
     * @param minAge    idade mínima, conferida pelo CPF, para assinar (contrato com menor de idade não vale sozinho)
     */
    public record Checkout(String provider, int graceDays, int minAge) {

        public Checkout {
            provider = provider == null || provider.isBlank() ? "off" : provider.strip();
            graceDays = graceDays <= 0 ? 5 : graceDays;
            minAge = minAge <= 0 ? 18 : minAge;
        }

        public boolean on() {
            return !"off".equals(provider);
        }
    }

    /** Os links de pagamento de cada oferta (mensal e anual). A oferta de fundador saiu em 12/12/2026. */
    public record Offers(String escritorMensal, String autorMensal, String escritorAnual, String autorAnual,
                         String autorPlusMensal, String autorPlusAnual) {
    }
}
