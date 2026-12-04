package com.booksmith.manuscript.api;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiteraryGenresTest {

    @Test
    void keepsTheAuthorsOrderWithoutRepeatsAndIgnoresCase() {
        assertThat(LiteraryGenres.clean(List.of(" Romance", "horror", "romance"))).containsExactly("romance", "horror");
        assertThat(LiteraryGenres.clean(null)).isEmpty();
    }

    @Test
    void onlyGenresFromTheListAndAtMostThree() {
        assertThatThrownBy(() -> LiteraryGenres.clean(List.of("pornografia")))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("book_genres_invalid");
        assertThatThrownBy(() -> LiteraryGenres.clean(Arrays.asList("romance", null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> LiteraryGenres.clean(List.of("romance", "horror", "fantasy", "drama")))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("book_genres_invalid");
    }
}
