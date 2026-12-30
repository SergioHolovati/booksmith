package com.booksmith.marketing.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;
import java.util.UUID;

/**
 * Quem vê e usa o marketing; para as outras contas ele não existe (404). Vale {@code only-users}
 * ({@code MARKETING_ONLY_USERS}) e, vazia, {@code unlimited-users} ({@code UNLIMITED_USERS}, a conta do dono). Só
 * abre para todos com as duas vazias. A página pública de um livro abre para qualquer um quando o autor publica.
 * {@code leadsEnabled} ({@code MARKETING_LEADS_ENABLED}) liga o "me avise do lançamento" (guarda e-mail de leitor).
 */
@ConfigurationProperties("booksmith.marketing")
public record MarketingProperties(Set<UUID> onlyUsers, Set<UUID> unlimitedUsers, boolean leadsEnabled) {

    public MarketingProperties {
        onlyUsers = onlyUsers == null ? Set.of() : Set.copyOf(onlyUsers);
        unlimitedUsers = unlimitedUsers == null ? Set.of() : Set.copyOf(unlimitedUsers);
    }

    public boolean allowed(UUID userId) {
        Set<UUID> users = onlyUsers.isEmpty() ? unlimitedUsers : onlyUsers;
        return users.isEmpty() || users.contains(userId);
    }
}
