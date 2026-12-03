package com.booksmith.identity.internal.user;

import com.booksmith.notification.api.RecipientLocales;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** O idioma da conta do e-mail, para o e-mail sair nele. */
@Component
@RequiredArgsConstructor
class UserRecipientLocales implements RecipientLocales {

    private final UserRepository users;

    @Override
    @Transactional(readOnly = true)
    public Optional<String> localeOf(String email) {
        return email == null ? Optional.empty() : users.findByEmailIgnoreCase(email).map(User::getLocale);
    }
}
