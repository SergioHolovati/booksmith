package com.booksmith.identity.internal.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CpfTest {

    @Test
    void checkDigitsFollowTheRevenueRule() {
        assertThat(Cpf.valid(Cpf.normalize("404.428.201-35"))).isTrue();
        assertThat(Cpf.valid("40442820136")).isFalse();
        assertThat(Cpf.valid("11111111111")).isFalse();
        assertThat(Cpf.normalize("123")).isNull();
        assertThat(Cpf.masked("40442820135")).isEqualTo("404.***.***-35");
    }

    @Test
    void deceasedNullAndCancelledCannotBeUsed() {
        assertThat(SerproCpfVerifier.BLOCKED_STATUS).containsExactlyInAnyOrder("3", "5", "8", "9");
    }
}
