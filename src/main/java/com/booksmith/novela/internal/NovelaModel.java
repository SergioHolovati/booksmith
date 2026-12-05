package com.booksmith.novela.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** O que a tela da novela recebe: o roteiro (episódios, cenas, falas), os momentos do livro e os filmes. */
public final class NovelaModel {

    /** O máximo de falas numa cena (5 segundos não cabem mais que isso). */
    public static final int MAX_LINES = 6;
    /** O máximo de cenas num filme (um minuto com cenas de 5 segundos). */
    public static final int MAX_FILM_SCENES = 12;

    private NovelaModel() {
    }

    /**
     * @param frameUrl  o quadro atual (null se não gerado)
     * @param videoUrl  o vídeo pronto (null enquanto não)
     * @param videoState null, queued, ready, failed ou moderated
     * @param frameReference de onde o quadro tira a cara dos personagens: {@code sheets} (folhas) ou {@code portraits}
     * @param speakerId      quem diz a narração em voz no vídeo (do elenco); null = o narrador, em off
     * @param voice          o tipo de voz (ex.: "voz de menina de 8 anos"); pode ser vazio
     * @param lines          as falas em ordem (quem diz, o texto e a voz); a narração é a legenda, as falas juntas
     * @param worldIds       os cenários e objetos da novela que aparecem na cena (folhas no quadro e no vídeo)
     * @param cameraShot     o plano: {@code wide}, {@code medium}, {@code close}, {@code extreme} ou {@code over}
     *                       (sobre o ombro); null = o do quadro
     * @param cameraMove     a câmera: {@code static}, {@code push}, {@code pull}, {@code track}, {@code handheld},
     *                       {@code orbit}, {@code crane} ou {@code follow}; null = movimento sutil
     * @param lighting       a luz da cena em poucas palavras (ex.: "fim de tarde, luz dourada pela janela"); pode ser
     *                       null
     */
    public record Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                        UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                        String videoError, String frameReference, UUID speakerId, String voice, List<Line> lines,
                        List<UUID> worldIds, String cameraShot, String cameraMove, String lighting, Integer seconds) {

        public Scene {
            worldIds = worldIds == null ? List.of() : List.copyOf(worldIds);
        }

        /** Sem duração própria: a do gerador. */
        public Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                     UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                     String videoError, String frameReference, UUID speakerId, String voice, List<Line> lines,
                     List<UUID> worldIds, String cameraShot, String cameraMove, String lighting) {
            this(id, position, description, narration, characterIds, frameImageId, frameUrl, frameApproved, videoState,
                    videoUrl, videoError, frameReference, speakerId, voice, lines, worldIds, cameraShot, cameraMove,
                    lighting, null);
        }

        public Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                     UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                     String videoError, String frameReference, UUID speakerId, String voice, List<Line> lines,
                     List<UUID> worldIds) {
            this(id, position, description, narration, characterIds, frameImageId, frameUrl, frameApproved, videoState,
                    videoUrl, videoError, frameReference, speakerId, voice, lines, worldIds, null, null, null);
        }

        public Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                     UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                     String videoError, String frameReference, UUID speakerId, String voice, List<Line> lines) {
            this(id, position, description, narration, characterIds, frameImageId, frameUrl, frameApproved, videoState,
                    videoUrl, videoError, frameReference, speakerId, voice, lines, List.of());
        }

        public Scene(UUID id, int position, String description, String narration, List<UUID> characterIds,
                     UUID frameImageId, String frameUrl, boolean frameApproved, String videoState, String videoUrl,
                     String videoError, String frameReference, UUID speakerId, String voice) {
            this(id, position, description, narration, characterIds, frameImageId, frameUrl, frameApproved, videoState,
                    videoUrl, videoError, frameReference, speakerId, voice, List.of());
        }
    }

    /**
     * Uma fala da cena.
     *
     * @param speakerId quem diz (do elenco, presente na cena); null = o narrador, em off
     * @param voice     como é a voz (ex.: "voz doce de menina de 8 anos"); pode ser vazio
     */
    public record Line(UUID speakerId, String text, String voice) {
    }

    /**
     * {@code chapterId}/{@code chapterTitle}: o capítulo de onde o episódio veio (null = roteiro do livro inteiro);
     * {@code filmWanted}: o autor pediu o episódio inteiro e o filme sai sozinho quando a última cena ficar pronta.
     */
    public record Episode(UUID id, int number, String title, String synopsis, boolean approved, UUID chapterId,
                          String chapterTitle, List<Scene> scenes, boolean filmWanted, String screenplay) {

        public Episode(UUID id, int number, String title, String synopsis, boolean approved, UUID chapterId,
                       String chapterTitle, List<Scene> scenes, boolean filmWanted) {
            this(id, number, title, synopsis, approved, chapterId, chapterTitle, scenes, filmWanted, null);
        }
    }

    /**
     * Um filme montado com as cenas prontas que o autor escolheu.
     *
     * @param status rendering, ready ou failed
     */
    public record Film(UUID id, String title, List<UUID> sceneIds, String status, String url, String error,
                       Double seconds, Instant createdAt) {
    }

    /** Um momento do livro que a IA separou; {@code used}: já tem episódio escrito a partir dele. */
    public record Moment(UUID id, UUID chapterId, Integer chapterPosition, String chapterTitle, int position,
                         String title, String summary, String excerpt, List<UUID> characterIds, boolean used) {
    }

    /**
     * {@code videoEnabled}: o servidor tem o gerador de vídeo ligado; {@code videoPaused}: ligado, mas sem crédito na
     * conta usada (os botões de vídeo ficam desligados até recarregar); {@code videoCredit}: de onde sai o crédito
     * ({@code own}, {@code house} ou {@code missing}, que pede a chave); {@code videoUsdPerSecond}: quanto o gerador
     * cobra por segundo, para a tela mostrar o custo antes de pedir o episódio inteiro; {@code higgsfield}: esta conta
     * pode escolher o segundo gerador (Higgsfield, na conta do Booksmith), que cobra {@code higgsfieldUsdPerSecond}.
     * Com {@code videoCredit} = {@code wallet} (saldo pré-pago, 05/12/2026): {@code walletBalanceCents} é o saldo e
     * {@code videoCentsPerSecond}/{@code higgsfieldCentsPerSecond} o preço em centavos por segundo (0 = não vende),
     * e os {@code …DraftCentsPerSecond}, o do rascunho em 480p.
     */
    public record Script(List<Episode> episodes, List<Film> films, List<Moment> moments, boolean videoEnabled,
                         int sceneSeconds, boolean videoPaused, String videoCredit, double videoUsdPerSecond,
                         boolean higgsfield, double higgsfieldUsdPerSecond, long walletBalanceCents,
                         long videoCentsPerSecond, long higgsfieldCentsPerSecond, long videoDraftCentsPerSecond,
                         long higgsfieldDraftCentsPerSecond) {

        public Script(List<Episode> episodes, List<Film> films, List<Moment> moments, boolean videoEnabled,
                      int sceneSeconds, boolean videoPaused, String videoCredit, double videoUsdPerSecond,
                      boolean higgsfield, double higgsfieldUsdPerSecond) {
            this(episodes, films, moments, videoEnabled, sceneSeconds, videoPaused, videoCredit, videoUsdPerSecond,
                    higgsfield, higgsfieldUsdPerSecond, 0, 0, 0, 0, 0);
        }
    }
}
