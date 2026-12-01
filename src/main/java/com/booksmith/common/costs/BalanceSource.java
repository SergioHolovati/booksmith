package com.booksmith.common.costs;

/**
 * O saldo que sobra num fornecedor pré-pago (FLUX, fal.ai), para o backoffice avisar antes de acabar. Cada módulo que
 * usa um fornecedor publica o seu; o monitoramento junta todos.
 */
public interface BalanceSource {

    /**
     * @param provider o nome que aparece na tela
     * @param amount   o saldo, ou null quando não deu para consultar (veja {@code note})
     * @param unit     USD ou credits
     * @param note     por que não há saldo (sem chave de leitura, fornecedor fora do ar), ou null
     * @param console  onde ver e recarregar
     */
    record Balance(String provider, Double amount, String unit, String note, String console) {
    }

    Balance balance();
}
