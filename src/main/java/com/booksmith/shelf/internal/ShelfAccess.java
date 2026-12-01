package com.booksmith.shelf.internal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Quem vê a Estante. Com {@code booksmith.shelf.only-users} preenchido (ids de conta separados por vírgula), a
 * Estante fica fechada ao público: só essas contas leem, publicam e comentam; para o resto (e para quem não entrou),
 * ela não existe. Vazio = aberta para todos.
 */
@Component
public class ShelfAccess {

    private final Set<UUID> onlyUsers;

    public ShelfAccess(@Value("${booksmith.shelf.only-users:}") String onlyUsers) {
        this.onlyUsers = parse(onlyUsers);
    }

    static Set<UUID> parse(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(text.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .map(UUID::fromString)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** A Estante está aberta para quem faz o pedido ({@code userId} vazio = visitante). */
    public boolean open(Optional<UUID> userId) {
        return onlyUsers.isEmpty() || userId.filter(onlyUsers::contains).isPresent();
    }

    /** Fechada ao público (só algumas contas). */
    public boolean restricted() {
        return !onlyUsers.isEmpty();
    }
}
