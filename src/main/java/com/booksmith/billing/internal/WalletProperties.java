package com.booksmith.billing.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Os créditos pré-pagos.
 *
 * @param enabled               liga o uso de créditos (desligado, a novela segue como antes: chave do autor ou casa)
 * @param provider              quem recebe o Pix: {@code asaas}, {@code fake} (local: o webhook de teste confirma) ou
 *                              {@code off} (sem compra; só os créditos dados pela equipe)
 * @param videoCreditsPerSecond créditos por segundo de vídeo, na resolução final
 * @param draftCreditsPerSecond créditos por segundo do rascunho em 480p
 * @param packs                 o preço de cada pacote, em centavos
 * @param creditsPerReal        quantos créditos cada real compra no pacote base (o bônus vem por cima)
 * @param bonusPercent          bônus de cada pacote, na mesma ordem (ex.: 0, 5, 10)
 * @param minAge                idade mínima, conferida pelo CPF, para comprar
 */
@ConfigurationProperties("booksmith.wallet")
public record WalletProperties(boolean enabled, String provider, long videoCreditsPerSecond, long draftCreditsPerSecond,
                               List<Long> packs, int creditsPerReal, List<Integer> bonusPercent, int minAge,
                               Asaas asaas) {

    public WalletProperties {
        provider = provider == null || provider.isBlank() ? "off" : provider.strip();
        packs = packs == null || packs.isEmpty() ? List.of(3000L, 6000L, 15000L) : List.copyOf(packs);
        creditsPerReal = creditsPerReal <= 0 ? 10 : creditsPerReal;
        bonusPercent = bonusPercent == null ? List.of() : List.copyOf(bonusPercent);
        minAge = minAge <= 0 ? 18 : minAge;
        asaas = asaas == null ? new Asaas(null, null, null) : asaas;
    }

    /**
     * @param baseUrl      https://api.asaas.com/v3 (produção) ou https://api-sandbox.asaas.com/v3
     * @param apiKey       a chave da API (só no .env do servidor)
     * @param webhookToken o token que o Asaas manda no cabeçalho {@code asaas-access-token} do webhook
     */
    public record Asaas(String baseUrl, String apiKey, String webhookToken) {
    }

    int bonus(int index) {
        return index < bonusPercent.size() ? bonusPercent.get(index) : 0;
    }
}
