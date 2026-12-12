package com.booksmith.billing.api;

import java.util.UUID;

/**
 * Cobrança da venda de livros na Estante: uma fatura do Asaas (o comprador escolhe Pix ou cartão na página do
 * Asaas) com split, a parte do autor indo direto para a carteira Asaas dele. A confirmação chega pelo webhook e vira
 * um {@link SalePaymentUpdate}. Desligada ({@code SHELF_SALES_ENABLED=false}), nada é vendido.
 */
public interface SalePayments {

    /**
     * As regras da venda, da configuração.
     *
     * @param enabled           liga a venda (precisa do aval do advogado e do contador)
     * @param feeCents          a taxa do pagamento, paga por quem compra (Pix do Asaas: R$ 1,99)
     * @param minAge            idade mínima para vender
     * @param refundDays        prazo do reembolso automático
     * @param refundReadPercent até quanto dos capítulos pagos lidos o reembolso é automático
     */
    record Settings(boolean enabled, int feeCents, int minAge, int refundDays, int refundReadPercent) {
    }

    /**
     * @param saleId       a compra (volta no webhook)
     * @param buyerId      quem paga (nome, CPF e e-mail vêm do cadastro)
     * @param description  o que aparece na fatura
     * @param totalCents   o que o comprador paga
     * @param walletId     a carteira Asaas do autor
     * @param authorCents  a parte do autor (o resto fica com o Booksmith)
     */
    record Charge(UUID saleId, UUID buyerId, String description, int totalCents, String walletId, int authorCents) {
    }

    /** A fatura criada: o comprador paga em {@code invoiceUrl}. */
    record Checkout(String paymentId, String invoiceUrl) {
    }

    Settings settings();

    /** A venda vale para esta conta: ligada para todos ou a conta está na lista de teste ({@code only-users}). */
    boolean enabledFor(UUID userId);

    /** 503 {@code shelf_payment_unavailable} se o Asaas não respondeu; 422 se falta CPF no cadastro. */
    Checkout create(Charge charge);

    /** Estorna o pagamento inteiro (o split volta junto); false se o Asaas recusou. */
    boolean refund(String paymentId);

    /** Publicado quando o Asaas avisa: pago, estornado ou vencido. */
    record SalePaymentUpdate(UUID saleId, String paymentId, Status status) {

        public enum Status { PAID, REFUNDED, EXPIRED }
    }
}
