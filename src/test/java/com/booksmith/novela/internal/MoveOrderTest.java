package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MoveOrderTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

    @Test
    void movesTheItemToThePositionAskedCountingFromOne() {
        assertThat(NovelaOrganizer.moved(List.of(A, B, C), C, 1)).containsExactly(C, A, B);
        assertThat(NovelaOrganizer.moved(List.of(A, B, C), A, 2)).containsExactly(B, A, C);
    }

    @Test
    void outOfRangeGoesToTheEnds() {
        assertThat(NovelaOrganizer.moved(List.of(A, B, C), B, 99)).containsExactly(A, C, B);
        assertThat(NovelaOrganizer.moved(List.of(A, B, C), B, -5)).containsExactly(B, A, C);
    }
}
