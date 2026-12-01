package com.booksmith.shelf.internal;

import com.booksmith.media.api.PublicMedia;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * O que a Estante mostra a qualquer um: a capa e as imagens dos capítulos de uma obra publicada (pública ou só por
 * link) e não removida pela moderação. Despublicou ou foi removida, o arquivo volta a abrir só para o dono.
 */
@Component
@RequiredArgsConstructor
class ShelfPublicMedia implements PublicMedia {

    private final JdbcClient jdbc;

    @Override
    public boolean isPublic(String key) {
        return jdbc.sql("""
                        select exists (select 1 from shelf.works w
                                        where w.removed_at is null and w.cover_url like :suffix)
                            or exists (select 1 from shelf.chapters c join shelf.works w on w.id = c.work_id
                                        where w.removed_at is null and strpos(c.html, :key) > 0)
                        """)
                .param("suffix", "%/" + key)
                .param("key", "/" + key)
                .query(Boolean.class)
                .single();
    }
}
