package com.booksmith.billing.api;

/**
 * O que cada plano libera na novela em vídeo (decidido em 12/12/2026). A novela é de todos os planos, paga com créditos
 * ou com a chave de API da própria pessoa; os planos pagos dão mais precisão.
 *
 * @param preciseScript    roteiro com o modelo mais preciso (Sonnet); sem = o do dia a dia (Haiku)
 * @param images           imagens de referência: rosto, folha do personagem, cenários, objetos e o quadro da cena;
 *                         sem = o personagem vai só pela descrição em texto e o vídeo sai direto do texto
 * @param versionsPerScene quantas versões de vídeo por cena (a segunda versão ainda vai ser feita)
 * @param resolution       a resolução do vídeo final ({@code 720p} ou {@code 1080p}); o rascunho é sempre 480p
 * @param maxSceneSeconds  a duração máxima de uma cena (5, 10 ou 15)
 */
public record NovelaLimits(boolean preciseScript, boolean images, int versionsPerScene, String resolution,
                           int maxSceneSeconds) {

    /** Grátis: Haiku, sem imagem, 1 versão, 720p e cenas de até 5 s. */
    public static final NovelaLimits BASIC = new NovelaLimits(false, false, 1, "720p", 5);
    /** Escritor e Autor: Sonnet, com imagens de referência, 2 versões, 1080p e cenas de até 15 s. */
    public static final NovelaLimits PRECISE = new NovelaLimits(true, true, 2, "1080p", 15);

    /** O que o plano libera (Escritor e Autor ainda iguais: a diferença entre os dois não foi definida). */
    public static NovelaLimits of(Plan plan) {
        return plan == Plan.GRATIS ? BASIC : PRECISE;
    }
}
