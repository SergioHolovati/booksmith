package com.booksmith.shelf.internal;

import com.booksmith.manuscript.api.Manuscripts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShelfStatsTest {

    private static final String CHROME = "Mozilla/5.0 (Linux; Android 14) Chrome/131.0 Mobile Safari/537.36";

    private final Set<String> keys = new HashSet<>();
    private final UUID owner = UUID.randomUUID();
    private final UUID chapter = UUID.randomUUID();
    private JdbcClient jdbc;
    private ValueOperations<String, String> values;
    private ShelfStats stats;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenAnswer(i -> keys.add(i.getArgument(0)));
        jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        // 02:30 UTC de 24/12 ainda é 23/12 em Brasília
        Clock clock = Clock.fixed(Instant.parse("2026-12-24T02:30:00Z"), ZoneOffset.UTC);
        stats = new ShelfStats(jdbc, redis, mock(Manuscripts.class), clock);
    }

    @Test
    void thePersonCountsOncePerChapterAndDay() {
        ShelfStats.Visit visit = new ShelfStats.Visit(null, "200.1.2.3", CHROME);
        stats.count(chapter, owner, visit);
        stats.count(chapter, owner, visit);
        stats.count(chapter, owner, new ShelfStats.Visit(null, "200.9.9.9", CHROME));

        verify(jdbc, times(2)).sql(anyString());
        assertThat(keys).hasSize(2).allMatch(k -> k.startsWith("shelf:read:" + chapter + ":2026-12-23:a"));
        // Nada de IP na chave: só o resumo
        assertThat(keys).noneMatch(k -> k.contains("200."));
    }

    @Test
    void theAuthorAndRobotsDoNotCount() {
        stats.count(chapter, owner, new ShelfStats.Visit(owner, "200.1.2.3", CHROME));
        stats.count(chapter, owner, new ShelfStats.Visit(null, "66.249.1.1", "Googlebot/2.1"));
        stats.count(chapter, owner, new ShelfStats.Visit(null, "1.1.1.1", null));
        stats.count(chapter, owner, new ShelfStats.Visit(null, "1.1.1.1", "WhatsApp/2.23"));

        verify(jdbc, never()).sql(anyString());
        // Leitor com conta conta pelo id, qualquer que seja o navegador
        stats.count(chapter, owner, new ShelfStats.Visit(UUID.randomUUID(), "1.1.1.1", null));
        verify(jdbc, times(1)).sql(anyString());
    }

    @Test
    void redisDownDoesNotBreakTheReading() {
        when(values.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenThrow(new IllegalStateException("down"));

        assertThatCode(() -> stats.count(chapter, owner, new ShelfStats.Visit(null, "200.1.2.3", CHROME)))
                .doesNotThrowAnyException();
        verify(jdbc, never()).sql(anyString());
    }

    @Test
    void theSameReaderIsTheSameKeyAndDifferentReadersAreNot() {
        UUID lia = UUID.randomUUID();
        assertThat(ShelfStats.who(new ShelfStats.Visit(lia, "a", "b"))).isEqualTo("u" + lia);
        String anon = ShelfStats.who(new ShelfStats.Visit(null, "200.1.2.3", CHROME));
        assertThat(anon).startsWith("a").hasSize(33)
                .isEqualTo(ShelfStats.who(new ShelfStats.Visit(null, "200.1.2.3", CHROME)))
                .isNotEqualTo(ShelfStats.who(new ShelfStats.Visit(null, "200.1.2.3", "Firefox/133")));
    }
}
