package com.booksmith.media.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * As imagens que a moderação separou: as que entraram e esperam o admin olhar ({@code pending}) e as recusadas na
 * hora ({@code blocked}: desde 03/12/2026 ficam 30 dias na quarentena, que só a equipe abre; as mais antigas não têm
 * imagem). O admin mantém ({@code kept}) ou remove ({@code removed}: a imagem sai do armazenamento) a pendente, e
 * libera ({@code released}: o mesmo arquivo passa a entrar para aquela pessoa; o vídeo da novela vira o da cena) ou
 * remove a recusada.
 */
public interface ImageReviews {

    /** @param reason nudez, violência, ódio ou ilegível */
    record Review(UUID id, UUID ownerId, String category, String url, double score, String status, String reason,
                  Instant createdAt, Instant decidedAt) {
    }

    /** As URLs, entre as dadas, de imagens que entraram e esperam a equipe olhar (podem ser removidas). */
    default java.util.Set<String> pendingAmong(java.util.Collection<String> urls) {
        return java.util.Set.of();
    }

    /** As pendentes primeiro, depois as últimas decididas e recusadas (até {@code limit}). */
    List<Review> list(int limit);

    /** @return false se não existe ou já foi decidida */
    boolean keep(UUID id, UUID adminId);

    /** Remove a imagem do armazenamento (a pendente ou a da quarentena). @return false se não existe ou já foi decidida */
    boolean remove(UUID id, UUID adminId);

    /**
     * Libera a recusada que está na quarentena: o arquivo passa a entrar para aquela pessoa (o reenvio não é barrado) e,
     * no vídeo da novela, vira o vídeo da cena ({@link Released}). @return false se não existe, já foi decidida ou
     * não tem a imagem guardada
     */
    boolean release(UUID id, UUID adminId);

    /**
     * Publicado quando o moderador libera um vídeo recusado: {@code subjectId} é a cena e {@code url} o vídeo, já
     * guardado no lugar dos vídeos.
     */
    record Released(UUID ownerId, String category, UUID subjectId, String url) {
    }
}
