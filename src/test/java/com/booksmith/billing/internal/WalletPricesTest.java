package com.booksmith.billing.internal;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WalletPricesTest {

    private final WalletService wallet = new WalletService(null,
            new WalletProperties(true, "fake", 60, 30, List.of(3000L, 6000L, 15000L), 10, List.of(0, 5, 10), 18, null),
            Clock.systemUTC());

    @Test
    void videoUsaSegundosVezesOsCreditosEOAjusteEmDobro() {
        assertThat(wallet.videoCredits(null, 5, false)).isEqualTo(300);
        assertThat(wallet.videoCredits(null, 5, true)).isEqualTo(600);
        // Rascunho em 480p usa os créditos dele
        assertThat(wallet.videoCredits("480p", 5, false)).isEqualTo(150);
        assertThat(wallet.videoCredits(null, -1, false)).isZero();
    }

    @Test
    void pacotesDaoCreditosComOBonusNaOrdem() {
        assertThat(wallet.packs()).containsExactly(new WalletService.Pack(3000, 300, 0),
                new WalletService.Pack(6000, 600, 30), new WalletService.Pack(15000, 1500, 150));
        // Pagamento menor que o pacote: os créditos do que chegou, sem bônus
        assertThat(wallet.creditsFor(2550)).isEqualTo(255);
    }

    @Test
    void creditosSoComONumeroNoIdiomaDaConta() {
        assertThat(WalletService.count(1250, "pt-BR")).isEqualTo("1.250");
        assertThat(WalletService.count(1250, "en")).isEqualTo("1,250");
        assertThat(WalletService.count(1250, null)).isEqualTo("1.250");
    }
}
