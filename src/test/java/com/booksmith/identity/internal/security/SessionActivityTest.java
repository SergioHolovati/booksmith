package com.booksmith.identity.internal.security;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Sessão fechada por inatividade (12/12/2026): o que conta como atividade e quanto tempo a sessão ganha. */
class SessionActivityTest {

    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");
    private static final UUID USER = UUID.randomUUID();

    @Test
    void writesAndTheHeartbeatCountButReadsRefreshAndLogoutDoNot() {
        assertThat(JwtAuthenticationFilter.countsAsActivity(request("PUT", "/api/v1/chapters/x/content"))).isTrue();
        assertThat(JwtAuthenticationFilter.countsAsActivity(request("POST", "/api/v1/auth/activity"))).isTrue();
        assertThat(JwtAuthenticationFilter.countsAsActivity(request("GET", "/api/v1/books"))).isFalse();
        assertThat(JwtAuthenticationFilter.countsAsActivity(request("POST", "/api/v1/auth/refresh"))).isFalse();
        assertThat(JwtAuthenticationFilter.countsAsActivity(request("POST", "/api/v1/auth/logout"))).isFalse();
    }

    @Test
    void idleTimeoutDefaultsToThirtyMinutes() {
        assertThat(properties(null).sessionIdleTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(properties(Duration.ofMinutes(5)).sessionIdleTimeout()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void newSessionLivesOnlyTheIdleTimeout() {
        Redis redis = new Redis();
        new SessionRegistry(redis.template, properties(null), clock()).open(USER, "Firefox");
        verify(redis.values).set(anyString(), eq(USER.toString()), eq(Duration.ofMinutes(30)));
    }

    @Test
    void activityExtendsByTheIdleTimeout() {
        Redis redis = new Redis();
        redis.session("s1", NOW.minus(Duration.ofDays(1)));
        new SessionRegistry(redis.template, properties(null), clock()).activity(USER, "s1");
        verify(redis.template).expire("auth:session:s1", Duration.ofMinutes(30));
    }

    @Test
    void activityNeverPassesTheAbsoluteLimit() {
        Redis redis = new Redis();
        redis.session("s1", NOW.minus(Duration.ofDays(30)).plus(Duration.ofMinutes(10)));
        new SessionRegistry(redis.template, properties(null), clock()).activity(USER, "s1");
        verify(redis.template).expire("auth:session:s1", Duration.ofMinutes(10));
    }

    @Test
    void expiredOrForeignSessionIsNotRevived() {
        Redis redis = new Redis();
        SessionRegistry sessions = new SessionRegistry(redis.template, properties(null), clock());
        sessions.activity(USER, "gone");
        redis.session("other", NOW);
        sessions.activity(UUID.randomUUID(), "other");
        verify(redis.template, never()).expire(eq("auth:session:gone"), any(Duration.class));
        verify(redis.template, never()).expire(eq("auth:session:other"), any(Duration.class));
    }

    @Test
    void refreshDoesNotExtendTheSession() {
        Redis redis = new Redis();
        when(redis.template.opsForSet()).thenReturn(mock());
        new SessionRegistry(redis.template, properties(null), clock()).touch(USER, "s1");
        verify(redis.template, never()).expire(eq("auth:session:s1"), any(Duration.class));
    }

    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        return request;
    }

    private static SecurityProperties properties(Duration idle) {
        return new SecurityProperties("test-secret-with-at-least-32-characters!!", Duration.ofHours(1),
                Duration.ofDays(30), "http://localhost:4200", List.of(), idle);
    }

    private static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @SuppressWarnings("unchecked")
    private static final class Redis {
        final StringRedisTemplate template = mock(StringRedisTemplate.class);
        final ValueOperations<String, String> values = mock(ValueOperations.class);
        final HashOperations<String, Object, Object> hashes = mock(HashOperations.class);

        Redis() {
            when(template.opsForValue()).thenReturn(values);
            when(template.opsForHash()).thenReturn(hashes);
            when(template.opsForSet()).thenReturn(mock());
        }

        void session(String id, Instant createdAt) {
            when(values.get("auth:session:" + id)).thenReturn(USER.toString());
            when(hashes.get("auth:session-info:" + id, "createdAt")).thenReturn(createdAt.toString());
        }
    }
}
