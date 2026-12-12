package com.booksmith.billing.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Venda de livros na Estante.
 *
 * @param enabled           liga a venda (desligada até o aval do advogado e do contador)
 * @param provider          quem cobra: {@code asaas} (chave e webhook da recarga), {@code fake} (local: o webhook de
 *                          teste confirma) ou {@code off}
 * @param feeCents          taxa do pagamento, paga por quem compra
 * @param minAge            idade mínima para vender
 * @param refundDays        prazo do reembolso automático
 * @param refundReadPercent até quanto dos capítulos pagos lidos o reembolso é automático
 */
@ConfigurationProperties("booksmith.sales")
public record SaleProperties(boolean enabled, String provider, int feeCents, int minAge, int refundDays,
                             int refundReadPercent) {

    public SaleProperties {
        provider = provider == null || provider.isBlank() ? "off" : provider.strip();
        feeCents = feeCents <= 0 ? 199 : feeCents;
        minAge = minAge <= 0 ? 18 : minAge;
        refundDays = refundDays <= 0 ? 7 : refundDays;
        refundReadPercent = refundReadPercent <= 0 ? 20 : refundReadPercent;
    }
}
