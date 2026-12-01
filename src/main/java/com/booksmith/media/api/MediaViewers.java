package com.booksmith.media.api;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Optional;
import java.util.UUID;

/**
 * Quem está pedindo um arquivo de {@code /media}. A identidade implementa (pelo cookie de mídia do app e pelo da
 * equipe, no backoffice): o navegador não manda o token de acesso numa {@code <img>}, só cookies.
 */
public interface MediaViewers {

    Optional<Viewer> viewer(HttpServletRequest request);

    /** {@code staff}: alguém da equipe, no backoffice (vê qualquer arquivo: moderação e suporte). */
    record Viewer(UUID userId, boolean staff) {
    }
}
