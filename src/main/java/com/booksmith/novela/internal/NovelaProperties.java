package com.booksmith.novela.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;
import java.util.UUID;

/**
 * @param onlyUsers se preenchido, só essas contas (ids) veem e usam a novela; para as outras ela não existe (404).
 *                  Enquanto o vídeo é testado com o crédito do fornecedor.
 */
@ConfigurationProperties("booksmith.novela")
public record NovelaProperties(Set<UUID> onlyUsers) {

    public NovelaProperties {
        onlyUsers = onlyUsers == null ? Set.of() : Set.copyOf(onlyUsers);
    }

    public boolean allowed(UUID userId) {
        return onlyUsers.isEmpty() || onlyUsers.contains(userId);
    }
}
