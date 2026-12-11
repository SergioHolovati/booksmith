package com.booksmith.common.time;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Tarefa agendada que roda em um servidor só (10/12/2026): com duas ou mais APIs no ar, cada uma dispara o mesmo
 * {@code @Scheduled}; a trava no Redis ({@code SET NX} com prazo) deixa só a primeira rodar, e as outras pulam a vez.
 * O prazo ({@code atMost}) é o teto: se o servidor cai no meio, a trava some sozinha. Redis fora do ar: roda assim
 * mesmo (hoje há um servidor só; ficar sem a limpeza ou o backup é pior que rodar duas vezes).
 *
 * <p>Uso: {@code RunAlone.run(runAlone, "lixeira", Duration.ofMinutes(30), () -> ...)}. O {@code runAlone} pode ser
 * null (testes de unidade): aí só roda.
 */
@Slf4j
@Component
public class RunAlone {

    private static final String PREFIX = "lock:scheduled:";
    /** Só apaga a trava se ainda for nossa (se o prazo venceu, outro servidor pode ter pegado). */
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    public RunAlone(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public static void run(RunAlone runAlone, String name, Duration atMost, Runnable task) {
        if (runAlone == null) {
            task.run();
        } else {
            runAlone.run(name, atMost, task);
        }
    }

    /** @return se rodou aqui (false: outro servidor está rodando agora) */
    public boolean run(String name, Duration atMost, Runnable task) {
        String key = PREFIX + name;
        String token = UUID.randomUUID().toString();
        Boolean mine;
        try {
            mine = redis.opsForValue().setIfAbsent(key, token, atMost);
        } catch (RuntimeException e) {
            log.warn("Tarefa {} sem a trava do Redis ({}): roda assim mesmo", name, e.getMessage());
            task.run();
            return true;
        }
        if (!Boolean.TRUE.equals(mine)) {
            log.debug("Tarefa {} já está rodando em outro servidor", name);
            return false;
        }
        try {
            task.run();
            return true;
        } finally {
            try {
                redis.execute(RELEASE, List.of(key), token);
            } catch (RuntimeException e) {
                log.warn("Tarefa {}: a trava não saiu agora e vence sozinha em {}", name, atMost);
            }
        }
    }
}
