package com.booksmith.shelf.internal;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ShelfAccessTest {

    private static final UUID DONO = UUID.randomUUID();

    @Test
    void withoutTheListTheShelfIsOpenToEveryoneIncludingVisitors() {
        ShelfAccess access = new ShelfAccess("");
        assertThat(access.restricted()).isFalse();
        assertThat(access.open(Optional.empty())).isTrue();
        assertThat(access.open(Optional.of(UUID.randomUUID()))).isTrue();
    }

    @Test
    void withTheListOnlyThoseAccountsSeeIt() {
        ShelfAccess access = new ShelfAccess(" " + DONO + " , " + UUID.randomUUID() + ",");
        assertThat(access.restricted()).isTrue();
        assertThat(access.open(Optional.of(DONO))).isTrue();
        assertThat(access.open(Optional.of(UUID.randomUUID()))).isFalse();
        assertThat(access.open(Optional.empty())).isFalse();
    }
}
