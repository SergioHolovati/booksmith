package com.booksmith.identity.internal.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limites por IP e por conta ({@code accountPerMinute} 0 = desligado). As rotas de autenticação têm limite baixo contra força bruta; em desenvolvimento ele é
 * maior, porque os testes de integração cadastram muitos usuários a partir do mesmo IP.
 */
@ConfigurationProperties("booksmith.security.rate-limit")
record RateLimitProperties(long generalPerMinute, long authPerMinute, long accountPerMinute) {
    // Um só construtor: com dois, o Spring não sabe qual usar para ler a configuração (a API não sobe)
}
