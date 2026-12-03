package com.booksmith.media.internal;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MediaKeysTest {

    private static final UUID OWNER = UUID.fromString("01a1b23b-3081-7a03-8a13-264f334b43f3");
    private static final String FILE = "9a1b2c3d-0000-4000-8000-123456789abc";

    @Test
    void chaveNovaFicaNaPastaDoDono() {
        String key = MediaKeys.of(OWNER, MediaKeys.GALLERY, "jpg");
        assertThat(key).startsWith(OWNER + "/gallery/").endsWith(".jpg");
        assertThat(MediaKeys.parse(key)).hasValueSatisfying(p -> {
            assertThat(p.ownerId()).isEqualTo(OWNER);
            assertThat(p.type()).isEqualTo("gallery");
        });
    }

    @Test
    void recusaQualquerCoisaForaDoPadrao() {
        assertThat(MediaKeys.parse(OWNER + "/gallery/../" + FILE + ".jpg")).isEmpty();
        assertThat(MediaKeys.parse(OWNER + "/gallery/" + FILE + ".html")).isEmpty();
        assertThat(MediaKeys.parse(OWNER + "/outros/" + FILE + ".jpg")).isEmpty();
        assertThat(MediaKeys.parse(OWNER + "/gallery/sub/" + FILE + ".jpg")).isEmpty();
        assertThat(MediaKeys.parse("")).isEmpty();
        assertThat(MediaKeys.parse(null)).isEmpty();
        // Formato antigo não abre pela rota: tudo já foi movido
        assertThat(MediaKeys.parse("gallery/" + OWNER + "/" + FILE + ".jpg")).isEmpty();
    }

    @Test
    void converteChaveAntiga() {
        assertThat(MediaKeys.fromLegacy("documents/" + OWNER + "/" + FILE + ".pdf"))
                .hasValue(OWNER + "/documents/" + FILE + ".pdf");
        assertThat(MediaKeys.fromLegacy(OWNER + "/documents/" + FILE + ".pdf")).isEmpty();
    }

    @Test
    void tipoConfere() {
        assertThat(MediaKeys.isType(OWNER + "/videos/" + FILE + ".mp4", MediaKeys.VIDEOS)).isTrue();
        assertThat(MediaKeys.isType(OWNER + "/gallery/" + FILE + ".jpg", MediaKeys.VIDEOS)).isFalse();
    }

    @Test
    void quarentenaEUmTipoConhecido() {
        String key = MediaKeys.of(OWNER, MediaKeys.QUARANTINE, "jpg");
        assertThat(MediaKeys.parse(key)).hasValueSatisfying(p -> assertThat(p.type()).isEqualTo("quarantine"));
    }
}
