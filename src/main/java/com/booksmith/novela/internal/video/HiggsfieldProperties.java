package com.booksmith.novela.internal.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * O segundo gerador de vídeo da novela: o Seedance 2.5 pela API do Higgsfield (paga por segundo, sem assinatura).
 *
 * @param provider     {@code higgsfield}, {@code fake} (vídeo de teste, sem custo) ou {@code off}; sem as chaves,
 *                     {@code higgsfield} vira off e o botão não aparece
 * @param keyId        o id da chave da API ({@code HIGGSFIELD_KEY_ID})
 * @param keySecret    o segredo da chave ({@code HIGGSFIELD_KEY_SECRET})
 * @param resolution   {@code 480p}, {@code 720p} (padrão) ou {@code 1080p}
 * @param usdPerSecond quanto custa cada segundo (para o custo na tela e na aba Custos do backoffice)
 */
@ConfigurationProperties("booksmith.novela.video.higgsfield")
public record HiggsfieldProperties(String provider, String keyId, String keySecret, String resolution,
                                   Double usdPerSecond) {

    public HiggsfieldProperties {
        resolution = resolution == null || resolution.isBlank() ? "720p" : resolution;
        usdPerSecond = usdPerSecond == null ? Double.valueOf(0.27) : usdPerSecond;
    }

    public String effectiveProvider() {
        if ("higgsfield".equals(provider) && (blank(keyId) || blank(keySecret))) {
            return "off";
        }
        return blank(provider) ? "off" : provider;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
