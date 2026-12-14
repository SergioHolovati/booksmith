package com.booksmith.identity.internal.security;

import com.booksmith.identity.internal.user.TokenHasher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Código de uso único que o login com Google devolve ao app no lugar do token: vale 60 segundos e uma vez só.
 * Assim, o que passa pela URL (e pode ficar no histórico do navegador) não abre a conta depois.
 */
@Component
public class OneTimeLoginCodes {

    static final Duration TTL = Duration.ofSeconds(60);
    private static final String PREFIX = "auth:login-code:";
    /** Tíquete para ligar o Google à conta de quem pediu, no perfil: vale 5 minutos e uma vez só. */
    static final Duration LINK_TTL = Duration.ofMinutes(5);
    private static final String LINK_PREFIX = "auth:google-link:";
    private static final String CHALLENGE_SEPARATOR = "|";

    private final StringRedisTemplate redis;

    public OneTimeLoginCodes(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Um código novo para o usuário; no Redis fica só o hash. */
    public String create(UUID userId) {
        return create(userId, null);
    }

    /**
     * Código do login que começou no app Android: {@code appChallenge} (SHA-256 hex do segredo do app) fica junto, e
     * o código só abre a sessão com o segredo ({@link #consume(String, String)}). Null = login pelo navegador.
     */
    public String create(UUID userId, String appChallenge) {
        String code = TokenHasher.randomUrlToken();
        String value = appChallenge == null ? userId.toString() : userId + CHALLENGE_SEPARATOR + appChallenge;
        redis.opsForValue().set(PREFIX + TokenHasher.sha256(code), value, TTL);
        return code;
    }

    /** Tíquete de vínculo com o Google para a conta logada. */
    public String createLinkTicket(UUID userId) {
        return store(LINK_PREFIX, userId, LINK_TTL);
    }

    /** A conta do tíquete de vínculo, que deixa de valer na hora. */
    public Optional<UUID> consumeLinkTicket(String ticket) {
        return take(LINK_PREFIX, ticket);
    }

    private String store(String prefix, UUID userId, Duration ttl) {
        String code = TokenHasher.randomUrlToken();
        redis.opsForValue().set(prefix + TokenHasher.sha256(code), userId.toString(), ttl);
        return code;
    }

    /** O usuário do código, que deixa de valer na mesma hora. Vazio se não existe, venceu ou já foi usado. */
    public Optional<UUID> consume(String code) {
        return consume(code, null);
    }

    /**
     * Como {@link #consume(String)}; um código do app só vale com o segredo cujo SHA-256 foi mandado no começo. O
     * código é gasto mesmo com o segredo errado: quem o interceptou não tem uma segunda chance.
     */
    public Optional<UUID> consume(String code, String appVerifier) {
        return Optional.ofNullable(takeRaw(PREFIX, code)).flatMap(value -> {
            int separator = value.indexOf(CHALLENGE_SEPARATOR);
            if (separator < 0) {
                return Optional.of(UUID.fromString(value));
            }
            String expected = value.substring(separator + 1);
            boolean matches = appVerifier != null && MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.US_ASCII),
                    TokenHasher.sha256(appVerifier).getBytes(StandardCharsets.US_ASCII));
            return matches ? Optional.of(UUID.fromString(value.substring(0, separator))) : Optional.empty();
        });
    }

    private Optional<UUID> take(String prefix, String code) {
        return Optional.ofNullable(takeRaw(prefix, code)).map(UUID::fromString);
    }

    private String takeRaw(String prefix, String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return redis.opsForValue().getAndDelete(prefix + TokenHasher.sha256(code));
    }
}
