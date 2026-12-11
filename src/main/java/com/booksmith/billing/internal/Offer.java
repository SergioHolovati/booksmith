package com.booksmith.billing.internal;

import com.booksmith.billing.api.Plan;

import java.util.List;

/**
 * Uma oferta exibida em "Meu plano": o preço e o link de pagamento do Asaas (null = o link ainda não foi configurado,
 * o app não mostra o botão).
 *
 * @param founder preço de fundador: anual, com o preço garantido nas renovações
 * @param cents   o valor de cada cobrança, em centavos (a assinatura automática usa)
 * @param cycle   {@code MONTHLY} ou {@code YEARLY}, como o Asaas chama
 */
public record Offer(String key, Plan plan, String price, String period, boolean founder, String url, int cents,
                    String cycle) {

    public static final String MONTHLY = "MONTHLY";
    public static final String YEARLY = "YEARLY";

    /** As quatro ofertas exibidas, na ordem da tela (fundador primeiro, que é a que queremos vender agora). */
    public static List<Offer> all(BillingProperties.Offers links) {
        return List.of(
                new Offer("escritor-fundador", Plan.ESCRITOR, "R$ 149", "por ano", true, blank(links.escritorFundador()),
                        14_900, YEARLY),
                new Offer("autor-fundador", Plan.AUTOR, "R$ 299", "por ano", true, blank(links.autorFundador()),
                        29_900, YEARLY),
                new Offer("escritor-mensal", Plan.ESCRITOR, "R$ 24,90", "por mês", false, blank(links.escritorMensal()),
                        2_490, MONTHLY),
                new Offer("autor-mensal", Plan.AUTOR, "R$ 49,90", "por mês", false, blank(links.autorMensal()),
                        4_990, MONTHLY));
    }

    private static String blank(String url) {
        return url == null || url.isBlank() ? null : url.strip();
    }
}
