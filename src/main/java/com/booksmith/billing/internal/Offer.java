package com.booksmith.billing.internal;

import com.booksmith.billing.api.Plan;

import java.util.List;

/**
 * Uma oferta exibida em "Meu plano": o preço e o link de pagamento do Asaas (null = o link ainda não foi configurado,
 * o app não mostra o botão).
 *
 * @param cents   o valor de cada cobrança, em centavos (a assinatura automática usa)
 * @param cycle   {@code MONTHLY} ou {@code YEARLY}, como o Asaas chama
 */
public record Offer(String key, Plan plan, String price, String period, String url, int cents,
                    String cycle) {

    public static final String MONTHLY = "MONTHLY";
    public static final String YEARLY = "YEARLY";

    /** As ofertas exibidas, na ordem da tela: mensais e anuais (a de fundador saiu em 12/12/2026; Autor+ em 01/01/2027). */
    public static List<Offer> all(BillingProperties.Offers links) {
        return List.of(
                new Offer("escritor-mensal", Plan.ESCRITOR, "R$ 29,90", "por mês", blank(links.escritorMensal()),
                        2_990, MONTHLY),
                new Offer("autor-mensal", Plan.AUTOR, "R$ 59,90", "por mês", blank(links.autorMensal()),
                        5_990, MONTHLY),
                new Offer("autor-plus-mensal", Plan.AUTOR_PLUS, "R$ 99,90", "por mês", blank(links.autorPlusMensal()),
                        9_990, MONTHLY),
                new Offer("escritor-anual", Plan.ESCRITOR, "R$ 239", "por ano", blank(links.escritorAnual()),
                        23_900, YEARLY),
                new Offer("autor-anual", Plan.AUTOR, "R$ 479", "por ano", blank(links.autorAnual()),
                        47_900, YEARLY),
                new Offer("autor-plus-anual", Plan.AUTOR_PLUS, "R$ 799", "por ano", blank(links.autorPlusAnual()),
                        79_900, YEARLY));
    }

    private static String blank(String url) {
        return url == null || url.isBlank() ? null : url.strip();
    }
}
