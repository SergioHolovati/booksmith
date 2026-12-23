package com.booksmith.identity.internal.growth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SignupOriginsTest {

    @Test
    void cleanKeepsSimpleValuesAndDropsAnythingElse() {
        assertThat(SignupOrigins.clean(" convite ")).isEqualTo("convite");
        assertThat(SignupOrigins.clean("beta_dezembro-2026")).isEqualTo("beta_dezembro-2026");
        assertThat(SignupOrigins.clean("grupo de fantasia")).isEqualTo("grupo de fantasia");
        assertThat(SignupOrigins.clean("<script>")).isNull();
        assertThat(SignupOrigins.clean("a\"b")).isNull();
        assertThat(SignupOrigins.clean("   ")).isNull();
        assertThat(SignupOrigins.clean(null)).isNull();
        assertThat(SignupOrigins.clean("x".repeat(120))).hasSize(SignupOrigins.MAX_VALUE);
    }

    @Test
    void originWithNothingUsableIsEmpty() {
        assertThat(new SignupOrigins.Origin("<x>", " ", null).cleaned().empty()).isTrue();
        assertThat(new SignupOrigins.Origin("whatsapp", null, null).cleaned().empty()).isFalse();
    }

    @Test
    void internalUsersSkipInvalidIds() {
        UUID one = UUID.randomUUID();
        assertThat(SignupOrigins.parseIds(one + ", nada ,")).containsExactly(one);
        assertThat(SignupOrigins.parseIds("")).isEmpty();
        assertThat(SignupOrigins.parseIds(null)).isEmpty();
    }
}
