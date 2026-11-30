package com.booksmith.assist.internal.illustration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Ilustrações com IA.
 *
 * @param provider        {@code flux} (Black Forest Labs), {@code fake} (imagem de teste, sem custo; desenvolvimento
 *                        e testes automáticos) ou {@code off}. Sem chave, {@code flux} fica desligado.
 * @param weeklyLimit     imagens por pessoa nos últimos 7 dias (só as que deram certo contam)
 * @param concurrency     gerações ao mesmo tempo, somando todas as pessoas
 * @param timeout         quanto esperar o fornecedor antes de desistir
 * @param flux            chave, modelo, endereço e o filtro de conteúdo (0 a 7; 0 é o mais rígido)
 * @param onlyUsers       se preenchido, só essas contas (ids) geram; as outras veem a geração desligada. Serve para
 *                        ligar no servidor e testar com o crédito do fornecedor antes de abrir para todos
 * @param unlimitedUsers  contas sem a cota semanal (a do dono, para testar)
 */
@ConfigurationProperties("booksmith.illustrations")
public record IllustrationProperties(String provider, int weeklyLimit, int concurrency, Duration timeout, Flux flux,
                                     java.util.Set<java.util.UUID> onlyUsers,
                                     java.util.Set<java.util.UUID> unlimitedUsers) {

    public IllustrationProperties {
        if (timeout == null) {
            timeout = Duration.ofSeconds(120);
        }
        if (flux == null) {
            flux = new Flux(null, null, null, 2, 4);
        }
        onlyUsers = onlyUsers == null ? java.util.Set.of() : java.util.Set.copyOf(onlyUsers);
        unlimitedUsers = unlimitedUsers == null ? java.util.Set.of() : java.util.Set.copyOf(unlimitedUsers);
    }

    /**
     * @param safetyTolerance       filtro do gerador quando há criança ou adolescente (0 é o mais rígido)
     * @param matureSafetyTolerance sem menores na imagem: mais permissivo com violência (terror)
     */
    public record Flux(String apiKey, String model, String baseUrl, int safetyTolerance,
                       int matureSafetyTolerance) {

        public Flux {
            model = model == null || model.isBlank() ? "flux-2-pro" : model;
            baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.bfl.ai" : baseUrl;
        }
    }

    /** O fornecedor efetivo: {@code flux} sem chave vira {@code off}. */
    public String effectiveProvider() {
        if ("flux".equals(provider) && (flux.apiKey() == null || flux.apiKey().isBlank())) {
            return "off";
        }
        return provider == null || provider.isBlank() ? "off" : provider;
    }
}
