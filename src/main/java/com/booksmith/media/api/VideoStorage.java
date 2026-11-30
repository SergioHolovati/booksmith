package com.booksmith.media.api;

import java.util.UUID;

/** Vídeos gerados (as cenas da novela), no mesmo armazenamento das imagens, servidos em /media/. */
public interface VideoStorage {

    /**
     * Guarda um MP4 e devolve a URL pública.
     *
     * @throws com.booksmith.common.error.ApiException 422 {@code video_invalid} se não for MP4; {@code video_too_large}
     */
    String store(UUID ownerId, byte[] mp4);

    /** Remove o vídeo; falhas são registradas e não propagadas. */
    void delete(String url);
}
