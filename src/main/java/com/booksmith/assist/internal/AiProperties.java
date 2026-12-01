package com.booksmith.assist.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração das sugestões de IA.
 *
 * @param provider    {@code anthropic} (API do Claude) ou {@code off}
 * @param dailyLimit  pedidos por pessoa em 24 horas
 * @param concurrency pedidos à IA ao mesmo tempo, somando todas as pessoas (os demais esperam na fila)
 */
@ConfigurationProperties("booksmith.ai")
public record AiProperties(String provider, int dailyLimit, int concurrency, Anthropic anthropic,
                           java.util.Set<java.util.UUID> unlimitedUsers) {

    /** Contas sem limite de uso (a do dono, para testar). */
    public static final int UNLIMITED = 999;

    public AiProperties {
        unlimitedUsers = unlimitedUsers == null ? java.util.Set.of() : java.util.Set.copyOf(unlimitedUsers);
    }

    /**
     * @param apiKey      vazio = sem chave: a API sobe com a IA desligada e um aviso no log
     * @param model       o modelo do dia a dia (revisão, sugestões, perguntas)
     * @param scriptModel o modelo do roteiro e dos momentos da novela, onde a precisão economiza vídeo; vazio = o
     *                    mesmo de {@code model}
     */
    public record Anthropic(String apiKey, String model, String scriptModel) {

        /** O modelo do roteiro da novela. */
        public String scriptModelOrDefault() {
            return scriptModel == null || scriptModel.isBlank() ? model : scriptModel;
        }
    }
}
