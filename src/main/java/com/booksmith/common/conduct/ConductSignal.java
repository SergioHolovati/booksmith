package com.booksmith.common.conduct;

import java.util.UUID;

/**
 * Um sinal de violação visto por algum módulo (imagem recusada confirmada pelo moderador, denúncia aceita, plágio,
 * reembolso abusivo, gasto de IA fora do normal), publicado como evento do Spring. O módulo de conduta transforma em
 * sugestão de strike, que só vale quando a equipe confirma. Publicar nunca derruba quem publicou.
 *
 * @param userId quem cometeu
 * @param kind   o tipo da violação
 * @param reason o que a pessoa vai ler no aviso, se a equipe confirmar (curto, sem dado de terceiros)
 * @param ref    de onde veio ("image:<id>", "report:work:<id>"…): o mesmo ref não vira duas sugestões
 */
public record ConductSignal(UUID userId, Kind kind, String reason, String ref) {

    public enum Kind {
        /** Conteúdo recusado pela moderação e confirmado pela equipe. */
        MODERATION,
        /** Política de uso: denúncia aceita na Estante, plágio. */
        POLICY,
        /** Uso de IA muito acima do normal (gasto ou automação). */
        AI_ABUSE,
        /** Reembolso abusivo: o segundo, ou depois de usar muita IA no período. */
        REFUND_ABUSE,
        /** Outro motivo, escrito pela equipe. */
        OTHER
    }
}
