package com.booksmith.support.internal;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AccountDirectoryTest {

    @Test
    void theSearchTextNeverActsAsAWildcard() {
        assertThat(AccountDirectory.like("ana")).isEqualTo("%ana%");
        assertThat(AccountDirectory.like("100%_a\\b")).isEqualTo("%100\\%\\_a\\\\b%");
    }

    @Test
    void theTicketKeepsTheProtocolThePersonReceived() {
        UUID id = UUID.fromString("0b6e1d2c-3f4a-4b5c-8d9e-a1b2c3d4e5f6");
        assertThat(AccountDirectory.protocol(id)).isEqualTo("BS-C3D4E5F6");
    }
}
