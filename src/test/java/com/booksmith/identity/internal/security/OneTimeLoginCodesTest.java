package com.booksmith.identity.internal.security;

import com.booksmith.identity.internal.user.TokenHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OneTimeLoginCodesTest {

    private final Map<String, String> store = new HashMap<>();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final OneTimeLoginCodes codes = new OneTimeLoginCodes(redis);
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        doAnswer(i -> store.put(i.getArgument(0), i.getArgument(1))).when(values)
                .set(anyString(), anyString(), any(Duration.class));
        when(values.getAndDelete(anyString())).thenAnswer(i -> store.remove(i.<String>getArgument(0)));
    }

    @Test
    void browserCodeOpensOnceWithoutSecret() {
        String code = codes.create(userId);

        assertThat(codes.consume(code)).contains(userId);
        assertThat(codes.consume(code)).isEmpty();
    }

    @Test
    void appCodeOnlyOpensWithTheAppSecret() {
        String secret = "segredo-que-so-o-app-tem";
        String code = codes.create(userId, TokenHasher.sha256(secret));

        assertThat(codes.consume(code, secret)).contains(userId);
    }

    @Test
    void interceptedAppCodeIsUselessWithoutTheSecretAndBurnsOnTheFirstTry() {
        String secret = "segredo-que-so-o-app-tem";
        String code = codes.create(userId, TokenHasher.sha256(secret));

        assertThat(codes.consume(code)).isEmpty();
        // Gasto na tentativa errada: nem o app consegue depois (faz o login de novo)
        assertThat(codes.consume(code, secret)).isEmpty();

        String other = codes.create(userId, TokenHasher.sha256(secret));
        assertThat(codes.consume(other, "outro-segredo")).isEmpty();
    }
}
