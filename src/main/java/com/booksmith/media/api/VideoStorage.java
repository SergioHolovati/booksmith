package com.booksmith.media.api;

import java.util.List;
import java.util.UUID;

/** Vídeos gerados (as cenas e os filmes da novela), no mesmo armazenamento das imagens, servidos em /media/. */
public interface VideoStorage {

    /**
     * Confere e guarda a cena de vídeo; devolve a URL pública. A moderação olha um quadro por segundo, como olha as
     * imagens: nudez recusa (é vídeo gerado: zero sexualização); violência e símbolo de ódio entram e vão para a
     * revisão do admin (livro de terror e de guerra têm essas cenas).
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code video_invalid} se não for MP4; {@code video_too_large};
     *                                                 422 {@code video_blocked} se a moderação recusou; 503
     *                                                 {@code video_tools_unavailable} se não deu para conferir agora
     *                                                 (tentar de novo depois)
     */
    String store(UUID ownerId, byte[] mp4);

    /**
     * Idem, dizendo a que o vídeo pertence ({@code subjectId}: a cena da novela). Se a moderação recusar e o moderador
     * liberar depois, o vídeo volta para ela ({@link ImageReviews.Released}).
     */
    default String store(UUID ownerId, byte[] mp4, UUID subjectId) {
        return store(ownerId, mp4);
    }

    /**
     * Idem, dizendo se só há adultos na cena ({@code adults}): aí a nudez em dúvida (decote, roupa de banho, que o
     * classificador conta) entra e vai para a revisão da equipe em vez de ser recusada; a nudez clara continua
     * recusada. Com criança, adolescente ou personagem sem idade, a nudez em dúvida já recusa.
     */
    default String store(UUID ownerId, byte[] mp4, UUID subjectId, boolean adults) {
        return store(ownerId, mp4, subjectId);
    }

    /** Uma cena do filme: o vídeo já guardado e a narração (vira legenda). */
    record FilmScene(String videoUrl, String caption) {
    }

    /**
     * Junta as cenas (já conferidas) num MP4 só, vertical, com a narração de cada uma em legenda, e guarda.
     *
     * @return a URL pública do filme
     * @throws com.booksmith.common.error.ApiException 503 {@code video_tools_unavailable}; 502 {@code film_failed};
     *                                                 422 {@code film_scene_missing} se uma cena não está mais guardada
     */
    String film(UUID ownerId, List<FilmScene> scenes);

    /**
     * O acabamento do filme montado: {@code CINEMA} (filme filmado: cor das cenas igualada, tratamento de cor com
     * contraste, vinheta e granulação de película), {@code SOFT} (animação: cor igualada e contraste leve, sem
     * granulação) ou {@code NONE} (as cenas como vieram, como antes). Com acabamento, o volume das cenas também é
     * igualado, os cortes não estalam e o filme fecha com um fade.
     */
    enum Finish { CINEMA, SOFT, NONE }

    /** Idem, com o acabamento; o padrão (sem acabamento) é o de antes. */
    default String film(UUID ownerId, List<FilmScene> scenes, Finish finish) {
        return film(ownerId, scenes);
    }

    /**
     * O último quadro de um vídeo guardado por nós, em JPEG (a continuidade da cena seguinte); vazio se não deu (o
     * vídeo sumiu ou o serviço de vídeo não respondeu): a continuidade é um extra, nunca impede o vídeo.
     */
    default java.util.Optional<byte[]> lastFrame(String url) {
        return java.util.Optional.empty();
    }

    /** O vídeo guardado por nós (MP4); vazio se a URL não é daqui ou o arquivo sumiu. */
    default java.util.Optional<byte[]> read(String url) {
        return java.util.Optional.empty();
    }

    /** Remove o vídeo; falhas são registradas e não propagadas. */
    void delete(String url);
}
