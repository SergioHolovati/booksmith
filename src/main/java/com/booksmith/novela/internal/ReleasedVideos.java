package com.booksmith.novela.internal;

import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.ImageReviews;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;

/**
 * O moderador liberou um vídeo de cena que a moderação tinha recusado: ele vira o vídeo da cena (que estava como
 * "moderated"). Se o episódio foi pedido inteiro, o filme sai na próxima volta do {@link VideoJobs}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ReleasedVideos {

    private final JdbcClient jdbc;
    private final Clock clock;

    @EventListener
    void on(ImageReviews.Released released) {
        if (!ImageCategory.NOVELA_VIDEO.name().equals(released.category()) || released.subjectId() == null) {
            return;
        }
        int updated = jdbc.sql("""
                        update novela.scenes set video_status = 'ready', video_url = :url, video_error = null,
                               updated_at = :now
                         where id = :id and video_status = 'moderated'
                        """)
                .param("url", released.url()).param("now", Timestamp.from(Instant.now(clock)))
                .param("id", released.subjectId()).update();
        log.info("Vídeo da cena {} liberado pelo moderador ({})", released.subjectId(),
                updated == 1 ? "virou o vídeo da cena" : "a cena mudou ou não existe mais; fica só guardado");
    }
}
