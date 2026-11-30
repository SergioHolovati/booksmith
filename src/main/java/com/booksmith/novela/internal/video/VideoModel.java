package com.booksmith.novela.internal.video;

/**
 * Quem anima o quadro: o fal.ai (Kling, Seedance, Veo pela mesma API) ou um vídeo de teste sem custo. O pedido é
 * assíncrono: {@link #submit} devolve onde consultar; o {@code VideoJobs} consulta até ficar pronto.
 */
public interface VideoModel {

    String provider();

    String model();

    /** Segundos por cena (o que é cobrado). */
    int seconds();

    /**
     * @param image o quadro aprovado: URL https ou {@code data:image/jpeg;base64,…}
     * @throws com.booksmith.common.error.ApiException 502 {@code video_failed}; 422 {@code video_moderated}
     */
    Job submit(String prompt, String image);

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
