package com.booksmith.identity.internal.security;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateLimitingFilterTest {

    private final RateLimitProperties limits = new RateLimitProperties(3, 2, 0);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:00:30Z"), ZoneOffset.UTC);

    @Test
    void withRedisTheCountIsSharedByEveryServerInOneMinuteWindows() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(3L, 4L);
        RateLimitingFilter filter = new RateLimitingFilter(limits, events, redis, clock);

        assertThat(filter.allowed("api:1.2.3.4", 3)).isTrue();
        assertThat(filter.allowed("api:1.2.3.4", 3)).isFalse();
        long minute = clock.millis() / 60_000;
        verify(redis, org.mockito.Mockito.times(2))
                .execute(any(RedisScript.class), eq(List.of("rate:api:1.2.3.4:" + minute)), eq("120000"));
    }

    @Test
    void withoutRedisEachServerCountsAloneAsBefore() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any()))
                .thenThrow(new RedisConnectionFailureException("fora do ar"));
        RateLimitingFilter filter = new RateLimitingFilter(limits, events, redis, clock);

        assertThat(filter.allowed("auth:1.2.3.4", 2)).isTrue();
        assertThat(filter.allowed("auth:1.2.3.4", 2)).isTrue();
        assertThat(filter.allowed("auth:1.2.3.4", 2)).isFalse();
        assertThat(filter.allowed("auth:5.6.7.8", 2)).isTrue();
    }
}
