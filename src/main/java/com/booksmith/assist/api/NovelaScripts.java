package com.booksmith.assist.api;

import java.util.List;
import java.util.UUID;

/**
 * O roteiro da novela em vídeo: a IA lê o livro e divide a história em episódios curtos e verticais, cada um com
 * cenas de 5 segundos (o que a câmera mostra, a narração e quem aparece). O autor edita e aprova depois. Gasta um uso
 * de IA.
 */
public interface NovelaScripts {

    int MAX_EPISODES = 10;
    int SCENES_PER_EPISODE = 6;

    /**
     * @param cast     os personagens que podem aparecer (nome → id), só os do elenco
     * @param episodes de 1 a {@link #MAX_EPISODES}
     * @throws com.booksmith.common.error.ApiException 429 sem cota de IA; 422 {@code book_empty}; 503 IA fora
     */
    List<Episode> write(UUID ownerId, UUID bookId, String style, List<CastMember> cast, int episodes);

    record CastMember(UUID id, String name, String apparentAge) {
    }

    record Episode(String title, String synopsis, List<Scene> scenes) {
    }

    /** {@code characterIds}: só ids do elenco. */
    record Scene(String description, String narration, List<UUID> characterIds) {
    }
}
