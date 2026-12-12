package com.booksmith.identity.internal.security;

import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.identity.api.AuthenticatedUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Limite por conta logada (depois do token): soma os pedidos da pessoa em todos os aparelhos e IPs, contra robô com
 * conta. Usa a mesma contagem por minuto do {@link RateLimitingFilter} (Redis, ou a memória sem ele). Sem login, ou
 * com o limite 0, passa direto.
 */
class AccountRateLimitFilter extends OncePerRequestFilter {

    private final RateLimitingFilter counter;
    private final long perMinute;
    private final ApplicationEventPublisher events;

    AccountRateLimitFilter(RateLimitingFilter counter, long perMinute, ApplicationEventPublisher events) {
        this.counter = counter;
        this.perMinute = perMinute;
        this.events = events;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return perMinute <= 0 || "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)
                || counter.allowed("user:" + user.id(), perMinute)) {
            filterChain.doFilter(request, response);
            return;
        }
        events.publishEvent(new SecurityIncident(SecurityIncident.Kind.RATE_LIMITED, "account"));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType("application/problem+json");
        response.getWriter().write("""
                {"status":429,"title":"Too Many Requests","code":"rate_limited",\
                "detail":"Muitas requisições. Aguarde um instante e tente de novo."}""");
    }
}
