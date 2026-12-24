package com.booksmith.assist.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class VoiceGuardTest {

    private static final UUID USER = UUID.randomUUID();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final VoiceGuard guard = new VoiceGuard(redis,
            Clock.fixed(Instant.parse("2026-12-24T15:00:30Z"), ZoneOffset.UTC));

    VoiceGuardTest() {
        when(redis.opsForValue()).thenReturn(values);
    }

    private static String code(Throwable e) {
        return ((ApiException) e).getCode();
    }

    @Test
    void oneCommandAtATimeAndTheSlotIsFreedOnClose() {
        when(values.setIfAbsent(eq("voice:busy:" + USER), eq("1"), eq(VoiceGuard.BUSY_TTL))).thenReturn(true);
        when(values.increment(anyString())).thenReturn(1L);

        guard.acquire(USER).close();

        verify(values).increment(startsWith("voice:day:" + USER + ":2026-12-24"));
        verify(redis).delete("voice:busy:" + USER);
    }

    @Test
    void secondCommandWhileTheFirstRunsIsRefusedWithoutCounting() {
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);

        assertThatThrownBy(() -> guard.acquire(USER)).satisfies(e -> assertThat(code(e)).isEqualTo("voice_busy"));
        verify(values, never()).increment(anyString());
    }

    @Test
    void overTheMinuteOrDayLimitGivesBackTheCountAndTheSlot() {
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(values.increment(startsWith("voice:min:"))).thenReturn((long) VoiceGuard.PER_MINUTE + 1);

        assertThatThrownBy(() -> guard.acquire(USER)).satisfies(e -> assertThat(code(e)).isEqualTo("voice_too_fast"));
        verify(values).decrement(startsWith("voice:min:"));
        verify(redis).delete("voice:busy:" + USER);

        when(values.increment(startsWith("voice:min:"))).thenReturn(1L);
        when(values.increment(startsWith("voice:day:"))).thenReturn((long) VoiceGuard.PER_DAY + 1);
        assertThatThrownBy(() -> guard.acquire(USER)).satisfies(e -> assertThat(code(e)).isEqualTo("voice_limit"));
        verify(values).decrement(startsWith("voice:day:"));
    }
}
