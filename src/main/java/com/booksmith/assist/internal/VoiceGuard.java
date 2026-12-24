package com.booksmith.assist.internal;

import com.booksmith.common.error.ApiException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Os tetos do comando por voz, contados no Redis de forma atômica (pedidos em paralelo não furam): um comando de cada
 * vez por conta (uma conta nunca ocupa mais de uma vaga da fila de IA, que é de todos), {@link #PER_MINUTE} por
 * minuto e {@link #PER_DAY} por dia (horário de Brasília). Bem acima do uso normal: só segura robô e abuso.
 */
@Component
class VoiceGuard {

    static final int PER_MINUTE = 10;
    static final int PER_DAY = 300;
    static final Duration BUSY_TTL = Duration.ofSeconds(30);
    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");

    private final StringRedisTemplate redis;
    private final Clock clock;

    VoiceGuard(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** A vaga do comando; devolva com {@link Slot#close()}. @throws ApiException 429 voice_busy, voice_too_fast, voice_limit */
    Slot acquire(UUID userId) {
        String busy = "voice:busy:" + userId;
        // A trava expira sozinha: se o servidor cair no meio, a conta não fica presa
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(busy, "1", BUSY_TTL))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "voice_busy",
                    "Ainda estou entendendo o comando anterior. Espere um instante.");
        }
        try {
            long minute = clock.instant().getEpochSecond() / 60;
            count("voice:min:%s:%d".formatted(userId, minute), Duration.ofMinutes(2), PER_MINUTE, "voice_too_fast",
                    "Muitos comandos de voz seguidos. Espere um minuto.");
            count("voice:day:%s:%s".formatted(userId, LocalDate.now(clock.withZone(BRASILIA))), Duration.ofHours(26),
                    PER_DAY, "voice_limit", "Muitos comandos de voz hoje. Use os botões de leitura ou tente amanhã.");
        } catch (RuntimeException e) {
            redis.delete(busy);
            throw e;
        }
        return () -> redis.delete(busy);
    }

    private void count(String key, Duration ttl, int limit, String code, String message) {
        Long count = redis.opsForValue().increment(key);
        redis.expire(key, ttl);
        if (count != null && count > limit) {
            redis.opsForValue().decrement(key);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, message);
        }
    }

    /** A vaga ocupada; fechar libera para o próximo comando da conta. */
    interface Slot extends AutoCloseable {
        @Override
        void close();
    }
}
