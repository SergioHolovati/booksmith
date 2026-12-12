package com.booksmith.shelf.internal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShelfRankingTest {

    @Test
    void eachRankingCountsItsOwnSignalInItsOwnPeriodWithoutTheAuthor() {
        assertThat(ShelfReading.orderBy("read")).contains("shelf.library").contains("30 days")
                .contains("b.user_id <> w.owner_id").endsWith(" desc");
        assertThat(ShelfReading.orderBy("liked")).contains("shelf.likes").contains("30 days")
                .contains("l.user_id <> w.owner_id");
        assertThat(ShelfReading.orderBy("popular")).contains("shelf.likes").contains("7 days");
        assertThat(ShelfReading.orderBy("new")).isEqualTo("w.published_at desc");
    }

    @Test
    void anythingElseIsTheRecentlyUpdatedOrder() {
        assertThat(ShelfReading.orderBy(null)).isEqualTo("w.updated_at desc");
        assertThat(ShelfReading.orderBy("recent")).isEqualTo("w.updated_at desc");
        assertThat(ShelfReading.orderBy("'; drop table x")).isEqualTo("w.updated_at desc");
        assertThat(ShelfReading.RANKINGS).containsExactlyInAnyOrder("read", "liked");
    }
}
