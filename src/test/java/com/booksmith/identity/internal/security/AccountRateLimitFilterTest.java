package com.booksmith.identity.internal.security;

import com.booksmith.identity.api.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AccountRateLimitFilterTest {

    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final RateLimitingFilter counter = new RateLimitingFilter(new RateLimitProperties(1000, 1000, 2), events,
            null, Clock.systemUTC());

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private int status(AccountRateLimitFilter filter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/books");
        // Cada pedido de um IP diferente: o limite é da conta, não do IP
        request.setRemoteAddr("10.0.0." + (int) (Math.random() * 250));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void theAccountHasItsOwnLimitAcrossAddresses() throws Exception {
        var user = new AuthenticatedUser(UUID.randomUUID(), "ana", "Ana", "s1");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        AccountRateLimitFilter filter = new AccountRateLimitFilter(counter, 2, events);

        assertThat(List.of(status(filter), status(filter), status(filter))).containsExactly(200, 200, 429);
    }

    @Test
    void withoutLoginOrWithZeroLimitItPasses() throws Exception {
        AccountRateLimitFilter filter = new AccountRateLimitFilter(counter, 2, events);
        assertThat(List.of(status(filter), status(filter), status(filter))).containsOnly(200);

        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(UUID.randomUUID(), "bia", "Bia", "s2"), null, List.of()));
        AccountRateLimitFilter off = new AccountRateLimitFilter(counter, 0, events);
        assertThat(List.of(status(off), status(off), status(off))).containsOnly(200);
    }
}
