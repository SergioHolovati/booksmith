package com.booksmith.media.web;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.MediaViewers;
import com.booksmith.media.internal.MediaFiles;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A quarentena da moderação só abre para a equipe: nem o dono, nem como obra pública da Estante. */
class MediaControllerQuarantineTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final String QUARANTINE = OWNER + "/quarantine/" + UUID.randomUUID() + ".jpg";
    private static final String GALLERY = OWNER + "/gallery/" + UUID.randomUUID() + ".jpg";

    private final MediaFiles files = mock(MediaFiles.class);

    private MediaController controller(MediaViewers.Viewer viewer) {
        MediaViewers viewers = request -> Optional.ofNullable(viewer);
        // Tudo "público", para mostrar que nem a Estante abre a quarentena
        return new MediaController(List.of(viewers), List.of(key -> true), files);
    }

    private static MockHttpServletRequest get(String key) {
        return new MockHttpServletRequest("GET", MediaController.PREFIX + "/" + key);
    }

    @Test
    void theOwnerDoesNotSeeTheirRefusedImage() {
        assertThatThrownBy(() -> controller(new MediaViewers.Viewer(OWNER, false))
                .file(get(QUARANTINE), new MockHttpServletResponse()))
                .isInstanceOfSatisfying(ApiException.class, e -> org.assertj.core.api.Assertions
                        .assertThat(e.getCode()).isEqualTo("media_not_found"));
        verify(files, never()).open(anyString(), any());
    }

    @Test
    void nobodyOutsideTheTeamSeesIt() {
        assertThatThrownBy(() -> controller(null).file(get(QUARANTINE), new MockHttpServletResponse()))
                .isInstanceOf(ApiException.class);
        verify(files, never()).open(anyString(), any());
    }

    @Test
    void theTeamOpensItAndTheOwnerStillOpensTheirOtherFiles() {
        when(files.open(anyString(), any())).thenThrow(NoSuchKeyException.builder().build());
        assertThatThrownBy(() -> controller(new MediaViewers.Viewer(UUID.randomUUID(), true))
                .file(get(QUARANTINE), new MockHttpServletResponse())).isInstanceOf(ApiException.class);
        verify(files).open(QUARANTINE, null);
        assertThatThrownBy(() -> controller(new MediaViewers.Viewer(OWNER, false))
                .file(get(GALLERY), new MockHttpServletResponse())).isInstanceOf(ApiException.class);
        verify(files).open(GALLERY, null);
    }
}
