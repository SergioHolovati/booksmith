package com.booksmith.common.costs;

import java.util.Locale;

/**
 * Preço da API do Claude por milhão de tokens (entrada / saída). O cache lido sai por 10% da entrada e a escrita no
 * cache por 125%. Modelo desconhecido: pela família no nome (haiku, sonnet, opus); sem família, o preço do Sonnet.
 */
public final class ClaudePrices {

    private ClaudePrices() {
    }

    /** Uma busca na internet pela ferramenta do Claude (US$ 10 por mil buscas; conferir na tabela de preços). */
    public static final double WEB_SEARCH_USD = 0.01;

    /** US$ por milhão de tokens. */
    public record Price(double input, double output) {
    }

    public static Price of(String model) {
        String name = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (name.contains("haiku")) {
            return new Price(0.10, 0.50);
        }
        if (name.contains("opus")) {
            return new Price(4.0, 20.0);
        }
        return new Price(2.0, 10.0);
    }

    /** O custo de um pedido; a entrada é só a parte fora do cache (como a API conta). */
    public static double usd(String model, long input, long output, long cacheRead, long cacheWrite) {
        Price price = of(model);
        return (input * price.input() + output * price.output() + cacheRead * price.input() * 0.10
                + cacheWrite * price.input() * 1.25) / 1_000_000.0;
    }
}
