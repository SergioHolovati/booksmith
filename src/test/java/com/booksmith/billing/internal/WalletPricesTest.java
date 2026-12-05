package com.booksmith.billing.internal;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WalletPricesTest {

    private final WalletService wallet = new WalletService(null,
            new WalletProperties(true, "fake", Map.of("fal", 600L, "higgsfield", 390L, "higgsfield-draft", 190L), List.of(3000L, 6000L, 15000L),
                    List.of(0, 5, 10), 18, null),
            Clock.systemUTC());

    @Test
    void videoCobraSegundosVezesOPrecoEOAjusteEmDobro() {
        assertThat(wallet.videoCents("fal", 5, false)).isEqualTo(3000);
        assertThat(wallet.videoCents("higgsfield", 10, false)).isEqualTo(3900);
        assertThat(wallet.videoCents("higgsfield", 5, true)).isEqualTo(3900);
        assertThat(wallet.videoCents("outro", 5, false)).isZero();
        // Rascunho em 480p tem preço próprio; sem preço de rascunho, não vende
        assertThat(wallet.videoCents("higgsfield", "480p", 5, false)).isEqualTo(950);
        assertThat(wallet.videoCents("fal", "480p", 5, false)).isZero();
    }

    @Test
    void pacotesLevamOBonusNaOrdem() {
        assertThat(wallet.packs()).containsExactly(new WalletService.Pack(3000, 0), new WalletService.Pack(6000, 300),
                new WalletService.Pack(15000, 1500));
    }

    @Test
    void reaisNoFormatoBrasileiro() {
        assertThat(WalletService.brl(123456)).isEqualTo("R$ 1.234,56");
    }
}
