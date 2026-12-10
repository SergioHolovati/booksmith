package com.booksmith.common.time;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RunAloneTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AtomicInteger runs = new AtomicInteger();

    RunAloneTest() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void theFirstServerRunsAndLetsGoOfTheLockAfterwards() {
        when(values.setIfAbsent(eq("lock:scheduled:lixeira"), anyString(), eq(Duration.ofMinutes(30)))).thenReturn(true);

        boolean ran = new RunAlone(redis).run("lixeira", Duration.ofMinutes(30), runs::incrementAndGet);

        assertThat(ran).isTrue();
        assertThat(runs).hasValue(1);
        verify(redis).execute(any(RedisScript.class), eq(List.of("lock:scheduled:lixeira")), anyString());
    }

    @Test
    void anotherServerAlreadyRunningSkipsThisTurn() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

        boolean ran = new RunAlone(redis).run("lixeira", Duration.ofMinutes(30), runs::incrementAndGet);

        assertThat(ran).isFalse();
        assertThat(runs).hasValue(0);
        verify(redis, never()).execute(any(RedisScript.class), any(List.class), anyString());
    }

    @Test
    void withoutRedisItRunsAnywayAndWithoutTheLockInUnitTests() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("fora do ar"));

        assertThat(new RunAlone(redis).run("backup", Duration.ofHours(2), runs::incrementAndGet)).isTrue();
        RunAlone.run(null, "backup", Duration.ofHours(2), runs::incrementAndGet);

        assertThat(runs).hasValue(2);
    }
}
