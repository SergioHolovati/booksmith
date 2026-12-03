package com.booksmith.notification.api;

import java.util.Optional;

/**
 * O idioma de quem recebe um e-mail ({@code pt-BR} ou {@code en}), pelo endereço. O módulo de contas implementa; sem
 * conta (ou sem idioma escolhido), o e-mail sai em português.
 */
public interface RecipientLocales {

    Optional<String> localeOf(String email);
}
