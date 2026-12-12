package com.booksmith.monitoring.internal;

import com.booksmith.common.alerts.SecurityIncident;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProviderCreditWatchTest {

    private static final Instant NOW = Instant.parse("2026-12-11T23:31:00Z");

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ProviderCreditWatch watch;

    ProviderCreditWatchTest() {
        when(redis.opsForValue()).thenReturn(values);
        watch = new ProviderCreditWatch(redis, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void remembersTheLastRefusalForADay() {
        watch.on(new SecurityIncident(SecurityIncident.Kind.PROVIDER_NO_CREDIT, "flux"));
        verify(values).set("monitoring:provider-no-credit:flux", NOW.toString(), ProviderCreditWatch.KEEP);
    }

    @Test
    void ignoresOtherIncidentsAndUnknownProviders() {
        watch.on(new SecurityIncident(SecurityIncident.Kind.SERVER_ERROR, "flux"));
        watch.on(new SecurityIncident(SecurityIncident.Kind.PROVIDER_NO_CREDIT, "outro"));
        verify(values, never()).set(anyString(), anyString(), any(java.time.Duration.class));
    }

    @Test
    void listsWhoRefusedRecently() {
        when(values.get("monitoring:provider-no-credit:fal")).thenReturn(NOW.toString());
        assertThat(watch.recent()).containsExactly(new ProviderCreditWatch.ProviderAlert("fal", NOW));
    }

    @Test
    void withoutRedisTheListIsJustEmpty() {
        when(values.get(anyString())).thenThrow(new IllegalStateException("sem Redis"));
        assertThat(watch.recent()).isEmpty();
    }
}
