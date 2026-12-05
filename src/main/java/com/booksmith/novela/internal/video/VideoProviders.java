package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;

import java.util.Map;

/**
 * Os geradores de vídeo da novela: o principal (fal.ai) e o Higgsfield, quando ligado. O autor escolhe no pedido; a
 * cena guarda quem fez o vídeo, para o acompanhamento consultar o mesmo gerador.
 */
public final class VideoProviders {

    public static final String FAL = "fal";
    public static final String HIGGSFIELD = "higgsfield";

    private final VideoModel main;
    private final VideoModel higgsfield;
    private final Map<String, Double> usdPerSecond;

    public VideoProviders(VideoModel main, VideoModel higgsfield, double mainUsdPerSecond, double higgsfieldUsdPerSecond) {
        this.main = main;
        this.higgsfield = higgsfield;
        this.usdPerSecond = Map.of(FAL, mainUsdPerSecond, HIGGSFIELD, higgsfieldUsdPerSecond);
    }

    /** O Higgsfield está ligado (com chave, ou o de teste no ambiente local). */
    public boolean hasHiggsfield() {
        return higgsfield != null;
    }

    /**
     * O gerador que o autor pediu: vazio ou {@code fal} = o principal; {@code higgsfield} só se estiver ligado (sem
     * trocar calado por outro, que cobra diferente).
     */
    public String require(String requested) {
        if (requested == null || requested.isBlank() || FAL.equals(requested)) {
            return FAL;
        }
        if (!HIGGSFIELD.equals(requested)) {
            throw ApiException.unprocessable("novela_video_provider_invalid", "Escolha um gerador de vídeo da lista.");
        }
        if (!hasHiggsfield()) {
            throw ApiException.unprocessable("novela_higgsfield_off", "O gerador do Higgsfield não está ligado agora.");
        }
        return HIGGSFIELD;
    }

    /**
     * O gerador pelo nome guardado. Um vídeo do Higgsfield nunca é consultado no principal (a chave da fal.ai não vai
     * para outro lugar): com o Higgsfield desligado, recusa.
     */
    public VideoModel get(String name) {
        if (HIGGSFIELD.equals(name)) {
            if (higgsfield == null) {
                throw ApiException.unprocessable("novela_higgsfield_off", "O gerador do Higgsfield não está ligado agora.");
            }
            return higgsfield;
        }
        return main;
    }

    public double usdPerSecond(String name) {
        return usdPerSecond.get(HIGGSFIELD.equals(name) ? HIGGSFIELD : FAL);
    }
}
