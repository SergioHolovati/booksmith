package com.booksmith.novela.internal.video;

import java.util.List;

/**
 * Quem anima o quadro: o fal.ai (Kling, Seedance, Veo pela mesma API) ou um vídeo de teste sem custo. O pedido é
 * assíncrono: {@link #submit} devolve onde consultar; o {@code VideoJobs} consulta até ficar pronto.
 */
public interface VideoModel {

    /**
     * Uma cena para animar.
     *
     * @param frame      o quadro aprovado: URL https ou {@code data:image/jpeg;base64,…}
     * @param references as referências dos personagens (as folhas aprovadas), na ordem em que o prompt as cita: o
     *                   quadro é {@code @Image1}, a primeira referência {@code @Image2} e assim por diante
     */
    record Shot(String prompt, String frame, List<String> references) {
    }

    /**
     * O modelo usa as referências dos personagens e gera som e fala (Seedance). Os outros animam só o quadro, sem
     * som: o prompt deles não cita {@code @Image}.
     */
    default boolean usesReferences() {
        return false;
    }

    String provider();

    String model();

    /** Segundos por cena (o que é cobrado). */
    int seconds();

    /**
     * @throws com.booksmith.common.error.ApiException 502 {@code video_failed}; 422 {@code video_moderated}
     */
    Job submit(Shot shot);

    /** Onde consultar e onde buscar o resultado (as duas do fornecedor). */
    record Job(String statusUrl, String responseUrl) {
    }

    Check check(Job job);

    /** {@code state}: queued, ready, failed ou moderated; {@code bytes} só em ready. */
    record Check(String state, byte[] bytes, String error) {

        static Check waiting() {
            return new Check("queued", null, null);
        }
    }
}
