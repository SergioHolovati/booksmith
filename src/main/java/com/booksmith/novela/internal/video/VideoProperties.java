package com.booksmith.novela.internal.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Vídeo da novela.
 *
 * @param provider {@code fal}, {@code fake} (vídeo de teste, sem custo) ou {@code off}; sem chave, {@code fal} vira off
 * @param apiKey   a chave do fal.ai ({@code FAL_KEY})
 * @param model    o modelo de imagem para vídeo no fal.ai (Kling 2.1 Standard por padrão: 5 s, vertical)
 * @param seconds  duração de cada cena
 */
@ConfigurationProperties("booksmith.novela.video")
public record VideoProperties(String provider, String apiKey, String model, int seconds) {

    public VideoProperties {
        model = model == null || model.isBlank() ? "fal-ai/kling-video/v2.1/standard/image-to-video" : model;
        seconds = seconds <= 0 ? 5 : seconds;
    }

    public String effectiveProvider() {
        if ("fal".equals(provider) && (apiKey == null || apiKey.isBlank())) {
            return "off";
        }
        return provider == null || provider.isBlank() ? "off" : provider;
    }
}
