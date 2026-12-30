package com.booksmith.marketing.internal;

import com.booksmith.media.api.PublicMedia;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A capa de um livro com página de marketing publicada abre para qualquer um (é a capa que o autor tinha ao
 * publicar). Tirou a página do ar, a capa volta a abrir só para o dono.
 */
@Component
@RequiredArgsConstructor
class MarketingPublicMedia implements PublicMedia {

    private final JdbcClient jdbc;

    @Override
    public boolean isPublic(String key) {
        return jdbc.sql("select exists (select 1 from marketing.pages where published and cover_url like :suffix)")
                .param("suffix", "%/" + key.replace("%", "\\%").replace("_", "\\_"))
                .query(Boolean.class)
                .single();
    }
}
