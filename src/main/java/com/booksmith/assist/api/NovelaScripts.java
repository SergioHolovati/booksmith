package com.booksmith.assist.api;

import java.util.List;
import java.util.UUID;

/**
 * O roteiro da novela em vídeo, em duas etapas: primeiro a IA lê o livro (ou um capítulo) e escreve o roteiro de cada
 * episódio, em texto, que o autor lê, ajusta e aprova; depois as cenas de cada episódio saem desse roteiro (o que a
 * câmera mostra, quem fala, quanto dura). Cada etapa gasta um uso de IA.
 */
public interface NovelaScripts {

    int MAX_EPISODES = 10;
    /** O máximo de cenas num episódio (de 5 a 15 segundos cada). */
    int MAX_SCENES = 12;
    /** O tamanho máximo do roteiro de um episódio. */
    int MAX_SCREENPLAY = 6000;
    /** As durações de cena que os geradores aceitam. */
    java.util.Set<Integer> SECONDS = java.util.Set.of(5, 10, 15);

    /**
     * Etapa 1: o roteiro de cada episódio, em texto (sem cenas ainda).
     *
     * @param cast     os personagens que podem aparecer (nome → id), só os do elenco
     * @param episodes  de 1 a {@link #MAX_EPISODES}; 0 = a IA decide pelos arcos da história
     * @param chapterId só este capítulo vira roteiro; null = o livro inteiro
     * @throws com.booksmith.common.error.ApiException 429 sem cota de IA; 422 {@code book_empty}; 404
     *                                                 {@code chapter_not_found}; 503 IA fora
     */
    default List<Episode> write(UUID ownerId, UUID bookId, String style, List<CastMember> cast, int episodes,
                                UUID chapterId) {
        return write(ownerId, bookId, style, cast, episodes, chapterId, false);
    }

    /** @param kids novela infantil: o roteiro segue as regras de público infantil */
    List<Episode> write(UUID ownerId, UUID bookId, String style, List<CastMember> cast, int episodes, UUID chapterId,
                        boolean kids);

    /**
     * Etapa 2: as cenas de um episódio, a partir do roteiro dele (aprovado pelo autor). O capítulo, quando há, vai
     * junto para os detalhes (lugar, luz, roupa). Gasta um uso de IA.
     *
     * @param chapterId o capítulo do episódio; null = sem o texto do livro, só o roteiro
     * @throws com.booksmith.common.error.ApiException 429 sem cota; 422 {@code novela_screenplay_empty}; 503 IA fora
     */
    default List<Scene> scenes(UUID ownerId, UUID bookId, String style, List<CastMember> cast, String title,
                               String screenplay, UUID chapterId) {
        return scenes(ownerId, bookId, style, cast, title, screenplay, chapterId, false);
    }

    /** @param kids novela infantil */
    List<Scene> scenes(UUID ownerId, UUID bookId, String style, List<CastMember> cast, String title,
                       String screenplay, UUID chapterId, boolean kids);

    /**
     * @param aliases como o livro também chama o personagem (apelido, sobrenome), para a IA não confundir ninguém
     * @param look    os traços da ficha (ex.: "feminino, cabelo ruivo, olhos verdes"); pode ser vazio
     */
    record CastMember(UUID id, String name, String apparentAge, List<String> aliases, String look) {

        public CastMember(UUID id, String name, String apparentAge) {
            this(id, name, apparentAge, List.of(), null);
        }

        public CastMember {
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }
    }

    int MAX_MOMENTS = 30;

    /**
     * Pré-análise: a IA separa os momentos do livro (ou de um capítulo) que rendem cena na novela, na ordem. O autor
     * escolhe quais viram roteiro. Gasta um uso de IA.
     *
     * @param cast      o elenco da novela (para marcar quem aparece)
     * @param chapterId só este capítulo; null = o livro inteiro
     * @throws com.booksmith.common.error.ApiException 429 sem cota; 422 {@code book_empty}; 404
     *                                                 {@code chapter_not_found}; 503 IA fora
     */
    List<Moment> moments(UUID ownerId, UUID bookId, List<CastMember> cast, UUID chapterId);

    /** Um momento do livro: o capítulo dele, o que acontece, um trecho e quem do elenco aparece. */
    record Moment(UUID chapterId, int chapterPosition, String chapterTitle, String title, String summary,
                  String excerpt, List<UUID> characterIds) {
    }

    /**
     * Um episódio por momento escolhido, na ordem dada, escrito a partir do trecho e do capítulo de cada momento.
     * Gasta um uso de IA.
     *
     * @param moments de 1 a {@link #MAX_EPISODES}
     */
    default List<Episode> writeFromMoments(UUID ownerId, UUID bookId, String style, List<CastMember> cast,
                                           List<Moment> moments) {
        return writeFromMoments(ownerId, bookId, style, cast, moments, false);
    }

    /** @param kids novela infantil */
    List<Episode> writeFromMoments(UUID ownerId, UUID bookId, String style, List<CastMember> cast,
                                   List<Moment> moments, boolean kids);

    /** {@code screenplay}: o roteiro do episódio em texto (etapa 1); {@code scenes} fica vazia até a etapa 2. */
    record Episode(String title, String synopsis, List<Scene> scenes, String screenplay) {

        public Episode(String title, String synopsis, List<Scene> scenes) {
            this(title, synopsis, scenes, null);
        }
    }

    int MAX_WORLD_ITEMS = 24;

    /**
     * O mundo da novela: a IA lê as cenas do roteiro e separa os cenários e os objetos importantes que se repetem,
     * cada um com uma descrição visual para a folha e as cenas em que aparece. Gasta um uso de IA.
     *
     * @param scenes as cenas do roteiro, na ordem (o índice na lista é a cena)
     * @param known  os nomes já cadastrados (a IA reaproveita em vez de criar outro igual)
     * @throws com.booksmith.common.error.ApiException 429 sem cota; 422 {@code novela_script_empty}; 503 IA fora
     */
    List<WorldItem> world(UUID ownerId, String bookTitle, String style, List<String> scenes, List<String> known);

    /**
     * @param kind   {@code location} ou {@code prop}
     * @param scenes os índices (de 0) das cenas em que aparece
     */
    record WorldItem(String kind, String name, String description, List<Integer> scenes) {
    }

    /** {@code characterIds}: só ids do elenco. */
    /**
     * @param speakerId quem diz a narração em voz (do elenco); null = o narrador, em off
     * @param voice     como é a voz (ex.: "voz de menina de 8 anos"); pode ser vazio
     */
    record Scene(String description, String narration, List<UUID> characterIds, UUID speakerId, String voice,
                 String cameraShot, String cameraMove, String lighting, Integer seconds) {

        public Scene(String description, String narration, List<UUID> characterIds, UUID speakerId, String voice,
                     String cameraShot, String cameraMove, String lighting) {
            this(description, narration, characterIds, speakerId, voice, cameraShot, cameraMove, lighting, null);
        }

        public Scene(String description, String narration, List<UUID> characterIds) {
            this(description, narration, characterIds, null, null);
        }

        public Scene(String description, String narration, List<UUID> characterIds, UUID speakerId, String voice) {
            this(description, narration, characterIds, speakerId, voice, null, null, null);
        }
    }

    /** Os planos da câmera: aberto, médio, close, close extremo e sobre o ombro. */
    java.util.Set<String> SHOTS = java.util.Set.of("wide", "medium", "close", "extreme", "over");
    /** Os movimentos: parada, aproxima, afasta, lateral, na mão, em volta, sobe e acompanhando. */
    java.util.Set<String> MOVES = java.util.Set.of("static", "push", "pull", "track", "handheld", "orbit", "crane",
            "follow");
}
