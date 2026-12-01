package com.booksmith.novela.internal.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Vídeo da novela.
 *
 * @param provider   {@code fal}, {@code fake} (vídeo de teste, sem custo) ou {@code off}; sem chave, {@code fal} vira
 *                   off
 * @param apiKey     a chave do fal.ai ({@code FAL_KEY})
 * @param model      o modelo no fal.ai: Seedance 2.5 reference-to-video por padrão (personagens de referência, som e
 *                   fala com a boca acompanhando); um modelo {@code kling} anima só o quadro, sem som
 * @param seconds    duração de cada cena
 * @param resolution do Seedance: {@code 480p}, {@code 720p} (padrão) ou {@code 1080p}
 * @param billingKey uma chave do fal.ai só de leitura do saldo ({@code FAL_BILLING_KEY}, preset READONLY ou
 *                   BILLING); vazia = não consulta o saldo antes e só pausa quando o fal.ai recusar por falta de crédito
 * @param minCredit  abaixo deste saldo (US$) a geração de vídeo pausa; padrão 3, um pouco mais que uma cena
 * @param houseUsers as contas que geram vídeo com o crédito do Booksmith; as outras usam a própria chave da fal.ai
 */
@ConfigurationProperties("booksmith.novela.video")
public record VideoProperties(String provider, String apiKey, String model, int seconds, String resolution,
                              String billingKey, Double minCredit, java.util.Set<java.util.UUID> houseUsers) {

    public static final String SEEDANCE = "bytedance/seedance-2.5/us/reference-to-video";

    public VideoProperties {
        model = model == null || model.isBlank() ? SEEDANCE : model;
        seconds = seconds <= 0 ? 5 : seconds;
        resolution = resolution == null || resolution.isBlank() ? "720p" : resolution;
        if (minCredit == null) {
            minCredit = Double.valueOf(3.0);
        }
        houseUsers = houseUsers == null ? java.util.Set.of() : java.util.Set.copyOf(houseUsers);
    }

    /** Há chave para consultar o saldo antes de cada vídeo. */
    public boolean checksBalance() {
        return billingKey != null && !billingKey.isBlank();
    }

    /** O modelo é da família Seedance (pedido com referências, som e fala). */
    public boolean seedance() {
        return model.startsWith("bytedance/seedance");
    }

    public String effectiveProvider() {
        if ("fal".equals(provider) && (apiKey == null || apiKey.isBlank())) {
            return "off";
        }
        return provider == null || provider.isBlank() ? "off" : provider;
    }
}
