package com.booksmith.conduct.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param strikeMonths  quantos meses um strike confirmado vale
 * @param banAt         com quantos strikes ativos a conta é banida
 * @param aiDailyUsd    gasto de IA de uma conta em 24 horas (dólares, só o que é custo nosso) que vira sugestão de
 *                      strike por abuso de IA; 0 desliga a vigilância
 */
@ConfigurationProperties("booksmith.conduct")
public record ConductProperties(int strikeMonths, int banAt, double aiDailyUsd) {

    public ConductProperties {
        strikeMonths = strikeMonths <= 0 ? 12 : strikeMonths;
        banAt = banAt <= 0 ? 3 : banAt;
        aiDailyUsd = aiDailyUsd < 0 ? 0 : aiDailyUsd;
    }
}
