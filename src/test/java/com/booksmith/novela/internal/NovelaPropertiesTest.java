package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NovelaPropertiesTest {

    @Test
    void withoutAListEveryoneSeesTheNovela() {
        assertThat(new NovelaProperties(null).allowed(UUID.randomUUID())).isTrue();
    }

    @Test
    void withAListOnlyThoseAccountsSeeIt() {
        UUID me = UUID.randomUUID();
        NovelaProperties testing = new NovelaProperties(Set.of(me));
        assertThat(testing.allowed(me)).isTrue();
        assertThat(testing.allowed(UUID.randomUUID())).isFalse();
    }
}
