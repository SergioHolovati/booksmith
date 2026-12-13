package com.booksmith.assist.api;

import java.util.List;
import java.util.Optional;

/**
 * Revisão automática da classificação indicativa de textos publicados (Estante): a IA lê cada capítulo e diz a faixa
 * mínima adequada (L, 10, 12, 14, 16 ou 18, ou BLOCKED) e os avisos de conteúdo que se aplicam. Não conta na cota de
 * IA do autor: é uma proteção da plataforma, não um pedido dele.
 */
public interface ContentRatings {

    /**
     * Classifica os capítulos inteiros. Vazio só com a IA desligada ({@code off}, ambiente sem IA). Capítulo que a IA
     * se recusa a ler volta BLOCKED; IA fora do ar ou resposta inválida: {@code ApiException} 503
     * {@code content_rating_unavailable} (nada passa sem a conferência).
     */
    Optional<List<ChapterVerdict>> rate(String workTitle, List<ChapterText> chapters);

    /** {@code key}: quem chama identifica o capítulo na resposta; {@code text}: texto puro, sem HTML. */
    record ChapterText(String key, String title, String text) {
    }

    /**
     * @param rating   L, 10, 12, 14, 16, 18 ou BLOCKED (pornografia, mesmo implícita, sexualização de menor ou
     *                 instruções perigosas: não aceito em nenhuma faixa)
     * @param warnings avisos da lista da Estante (violence, death, self_harm, abuse, drugs, sexual_content,
     *                 strong_language, suicide, eating_disorder)
     * @param reason   o motivo, curto e sem citar trechos explícitos
     */
    record ChapterVerdict(String key, String rating, List<String> warnings, String reason) {
    }
}
