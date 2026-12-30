package com.booksmith.identity.internal.security;

import com.booksmith.common.alerts.SecurityIncident;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Limite por IP. Rotas de autenticação têm limite mais baixo contra força bruta. O IP vem de {@code getRemoteAddr()}:
 * {@code server.forward-headers-strategy} resolve o IP real (o Caddy só aceita o da Cloudflare) sem confiar em um
 * X-Forwarded-For enviado pelo cliente.
 *
 * <p>Desde 10/12/2026 a conta fica no Redis, em janelas de um minuto, e vale para todos os servidores juntos (com dois,
 * cada um contando sozinho, o limite dobrava). Um script soma e põe o prazo numa ida só. Sem Redis (fora do ar ou nos
 * testes), conta na memória deste servidor, como antes.
 */
@Slf4j
class RateLimitingFilter extends OncePerRequestFilter {

    /** Soma 1 no contador da janela; o primeiro da janela põe o prazo (2 minutos: a janela e a folga do relógio). */
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>(
            "local n = redis.call('incr', KEYS[1]) if n == 1 then redis.call('pexpire', KEYS[1], ARGV[1]) end return n",
            Long.class);
    private static final String WINDOW_TTL_MS = Long.toString(Duration.ofMinutes(2).toMillis());

    private final RateLimitProperties limits;
    private final ApplicationEventPublisher events;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final AtomicBoolean redisDown = new AtomicBoolean();
    private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(10))
            .build();

    RateLimitingFilter(RateLimitProperties limits, ApplicationEventPublisher events, StringRedisTemplate redis,
                       Clock clock) {
        this.limits = limits;
        this.events = events;
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // Login (dos clientes e da equipe) e o "me avise" da página do livro (aberto, sem conta): limite mais baixo
        // contra força bruta e contra robô enchendo a lista do autor
        String uri = request.getRequestURI();
        boolean authRoute = uri.startsWith("/api/v1/auth/") || uri.startsWith("/api/v1/staff/auth/")
                || uri.startsWith("/api/v1/marketing/pages/") && uri.endsWith("/leads");
        String key = (authRoute ? "auth:" : "api:") + request.getRemoteAddr();
        if (allowed(key, authRoute ? limits.authPerMinute() : limits.generalPerMinute())) {
            filterChain.doFilter(request, response);
            return;
        }

        events.publishEvent(new SecurityIncident(SecurityIncident.Kind.RATE_LIMITED, authRoute ? "auth" : "api"));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType("application/problem+json");
        response.getWriter().write("""
                {"status":429,"title":"Too Many Requests","code":"rate_limited",\
                "detail":"Muitas requisições. Aguarde um instante e tente de novo."}""");
    }

    /** Cabe mais um pedido deste IP neste minuto? */
    boolean allowed(String key, long perMinute) {
        if (redis != null) {
            try {
                long minute = clock.millis() / 60_000;
                Long count = redis.execute(COUNT, List.of("rate:" + key + ":" + minute), WINDOW_TTL_MS);
                if (redisDown.compareAndSet(true, false)) {
                    log.info("Limite de pedidos voltou a contar no Redis");
                }
                return count == null || count <= perMinute;
            } catch (RuntimeException e) {
                if (redisDown.compareAndSet(false, true)) {
                    log.warn("Limite de pedidos sem o Redis ({}): conta só neste servidor", e.getMessage());
                }
            }
        }
        return buckets.get(key, k -> newBucket(perMinute)).tryConsume(1);
    }

    private static Bucket newBucket(long perMinute) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder().capacity(perMinute).refillGreedy(perMinute, Duration.ofMinutes(1)).build())
                .build();
    }
}
