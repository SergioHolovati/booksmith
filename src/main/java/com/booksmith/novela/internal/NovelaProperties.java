package com.booksmith.novela.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;
import java.util.UUID;

/**
 * Quem vê e usa a novela; para as outras contas ela não existe (404). Vale a primeira lista preenchida:
 * {@code only-users} ({@code NOVELA_ONLY_USERS}), depois {@code illustration-users} ({@code ILLUSTRATIONS_ONLY_USERS})
 * e por fim {@code unlimited-users} ({@code UNLIMITED_USERS}, a conta do dono). Só abre para todos com as três vazias:
 * liberar as ilustrações para todos, ou esquecer uma linha do {@code .env}, não abre a novela junto.
 */
@ConfigurationProperties("booksmith.novela")
public record NovelaProperties(Set<UUID> onlyUsers, Set<UUID> illustrationUsers, Set<UUID> unlimitedUsers) {

    public NovelaProperties {
        onlyUsers = onlyUsers == null ? Set.of() : Set.copyOf(onlyUsers);
        illustrationUsers = illustrationUsers == null ? Set.of() : Set.copyOf(illustrationUsers);
        unlimitedUsers = unlimitedUsers == null ? Set.of() : Set.copyOf(unlimitedUsers);
    }

    public NovelaProperties(Set<UUID> onlyUsers) {
        this(onlyUsers, null, null);
    }

    /** A lista que vale (vazia = todas as contas). */
    Set<UUID> effectiveUsers() {
        if (!onlyUsers.isEmpty()) {
            return onlyUsers;
        }
        return illustrationUsers.isEmpty() ? unlimitedUsers : illustrationUsers;
    }

    public boolean allowed(UUID userId) {
        Set<UUID> users = effectiveUsers();
        return users.isEmpty() || users.contains(userId);
    }
}
