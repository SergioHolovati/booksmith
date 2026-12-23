package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.manuscript.api.Manuscripts;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ShelfBetaTest {

    @Test
    void inviteTokensAreLongRandomAndUrlSafe() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String token = ShelfBeta.newToken();
            assertThat(token).hasSize(24).matches("[A-Za-z0-9_-]+");
            assertThat(ShelfBeta.validToken(token)).isTrue();
            seen.add(token);
        }
        assertThat(seen).hasSize(200);
    }

    @Test
    void aMalformedTokenIsRefusedWithoutTouchingTheDatabase() {
        JdbcClient jdbc = mock(JdbcClient.class);
        ShelfBeta beta = new ShelfBeta(jdbc, mock(Manuscripts.class), mock(UserDirectory.class), Clock.systemUTC());
        for (String token : new String[] {null, "", "curto", "x' or 1=1 --aaaaaaaaaaaaaaaa", "a".repeat(60)}) {
            assertThatThrownBy(() -> beta.invite(token, null))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo("shelf_beta_invite_not_found"));
            assertThatThrownBy(() -> beta.accept(token, UUID.randomUUID())).isInstanceOf(ApiException.class);
        }
        verify(jdbc, never()).sql(anyString());
    }
}
