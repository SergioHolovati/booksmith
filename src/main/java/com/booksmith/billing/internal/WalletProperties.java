package com.booksmith.billing.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Map;

/**
 * O saldo pré-pago.
 *
 * @param enabled              liga a cobrança pelo saldo (desligado, a novela segue como antes: chave do autor ou casa)
 * @param provider             quem recebe o Pix: {@code asaas}, {@code fake} (local: o webhook de teste confirma) ou
 *                             {@code off} (sem recarga; só o crédito dado pela equipe)
 * @param videoCentsPerSecond  preço de venda do segundo de vídeo, por gerador (fal, higgsfield), em centavos
 * @param packs                os valores de recarga oferecidos, em centavos
 * @param bonusPercent         bônus de cada pacote, na mesma ordem (ex.: 0, 5, 10)
 * @param minAge               idade mínima, conferida pelo CPF, para recarregar
 */
@ConfigurationProperties("booksmith.wallet")
public record WalletProperties(boolean enabled, String provider, Map<String, Long> videoCentsPerSecond,
                               List<Long> packs, List<Integer> bonusPercent, int minAge, Asaas asaas) {

    public WalletProperties {
        provider = provider == null || provider.isBlank() ? "off" : provider.strip();
        videoCentsPerSecond = videoCentsPerSecond == null ? Map.of() : Map.copyOf(videoCentsPerSecond);
        packs = packs == null || packs.isEmpty() ? List.of(3000L, 6000L, 15000L) : List.copyOf(packs);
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
