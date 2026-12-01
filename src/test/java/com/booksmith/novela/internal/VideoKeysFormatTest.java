package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VideoKeysFormatTest {

    @Test
    void onlyTheFalKeyShapeGoesToTheCheck() {
        assertThat(VideoKeys.FORMAT.matcher("1a2b3c4d-aaaa-bbbb:0123456789abcdef0123").matches()).isTrue();
        assertThat(VideoKeys.FORMAT.matcher("sem-dois-pontos-0123456789").matches()).isFalse();
        assertThat(VideoKeys.FORMAT.matcher("abc:def").matches()).isFalse();
        assertThat(VideoKeys.FORMAT.matcher("12345678:<script>alert(1)</script>").matches()).isFalse();
    }
}
