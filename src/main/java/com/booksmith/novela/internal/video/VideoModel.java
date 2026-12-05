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
     * @param apiKey     a chave do fornecedor do próprio autor; null = a do Booksmith
     */
    /**
     * @param video ao ajustar: o vídeo atual da cena (data URL ou https), que o gerador edita só no que o prompt pede;
     *              null = gerar do quadro
     */
    /**
     * @param previous continuidade: o vídeo da cena anterior (data URL ou https), que vai como referência para a cena
     *                 continuar dele; só nos geradores que aceitam ({@link #canContinue()}); null = sem
     */
    /**
     * @param seconds    a duração pedida para esta cena; 0 = a do gerador ({@link #seconds()})
     * @param resolution {@code 480p} no rascunho; null = a do gerador (configurada)
     */
    record Shot(String prompt, String frame, List<String> references, String apiKey, String video, String previous,
                int seconds, String resolution) {

        public Shot(String prompt, String frame, List<String> references, String apiKey, String video, String previous,
                    int seconds) {
            this(prompt, frame, references, apiKey, video, previous, seconds, null);
        }

        public Shot(String prompt, String frame, List<String> references, String apiKey, String video,
                    String previous) {
            this(prompt, frame, references, apiKey, video, previous, 0);
        }

        public Shot(String prompt, String frame, List<String> references, String apiKey, String video) {
            this(prompt, frame, references, apiKey, video, null);
        }

        public Shot(String prompt, String frame, List<String> references) {
            this(prompt, frame, references, null, null);
        }

        public Shot(String prompt, String frame, List<String> references, String apiKey) {
            this(prompt, frame, references, apiKey, null);
        }
    }

    /**
     * O modelo usa as referências dos personagens e gera som e fala (Seedance). Os outros animam só o quadro, sem
     * som: o prompt deles não cita {@code @Image}.
     */
    default boolean usesReferences() {
        return false;
    }

    /** O gerador aceita o vídeo da cena anterior como referência de continuidade (por enquanto, o Higgsfield). */
    default boolean canContinue() {
        return false;
    }

    /** O modelo ajusta um vídeo pronto (o vídeo atual como referência e só o que mudar): o Seedance. */
    default boolean canEdit() {
        return usesReferences();
    }

    String provider();

    String model();

    /** Segundos por cena (o que é cobrado). */
    int seconds();

    /**
     * Quantos segundos este gerador faz para a duração pedida (0 = a padrão). O Seedance faz 5, 10 e 15; um gerador
     * que não aceita a duração pedida fica com a mais próxima que aceita.
     */
    default int lengthOf(int wanted) {
        return wanted <= 0 ? seconds() : wanted;
    }

    /**
     * @throws com.booksmith.common.error.ApiException 502 {@code video_failed}; 422 {@code video_moderated}
     */
    Job submit(Shot shot);

    /**
     * O crédito do fornecedor acabou (ou está abaixo do mínimo): nenhum vídeo novo é pedido até recarregar. Os que já
     * estão na fila continuam.
     */
    default boolean outOfCredit() {
        return outOfCredit(null);
    }

    /** @param apiKey a chave do autor; null = a do Booksmith */
    default boolean outOfCredit(String apiKey) {
        return false;
    }

    /** O saldo da conta no fornecedor (US$), se a chave deixa ler; null se não dá para saber. */
    default Double balance(String apiKey) {
        return null;
    }

    /** O fornecedor aceita esta chave (consulta que não gasta nada). */
    enum KeyCheck { VALID, INVALID, UNKNOWN }

    default KeyCheck verifyKey(String apiKey) {
        return KeyCheck.UNKNOWN;
    }

    /** O erro de quem pede vídeo sem crédito no fornecedor. */
    static com.booksmith.common.error.ApiException noCredit() {
        return new com.booksmith.common.error.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "video_paused", "A geração de vídeo está pausada: acabou o crédito do fornecedor de vídeo. "
                + "Os quadros continuam funcionando.");
    }

    /** O erro de quem usa a própria chave e ficou sem crédito na conta dela. */
    static com.booksmith.common.error.ApiException noOwnCredit() {
        return new com.booksmith.common.error.ApiException(org.springframework.http.HttpStatus.PAYMENT_REQUIRED,
                "video_own_credit", "Sua conta na fal.ai está sem crédito. Recarregue em fal.ai e tente de novo.");
    }

    /** Onde consultar e onde buscar o resultado (as duas do fornecedor); {@code apiKey}: a do pedido (null = a nossa). */
    record Job(String statusUrl, String responseUrl, String apiKey) {

        public Job(String statusUrl, String responseUrl) {
            this(statusUrl, responseUrl, null);
        }
    }

    Check check(Job job);

    /** {@code state}: queued, ready, failed ou moderated; {@code bytes} só em ready. */
    record Check(String state, byte[] bytes, String error) {

        static Check waiting() {
            return new Check("queued", null, null);
        }
    }
}
