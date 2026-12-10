package com.booksmith.novela.internal;

import com.booksmith.common.i18n.AppMessages;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** O e-mail de quando o filme termina na fila: pronto ou não deu certo (a montagem leva minutos). */
@Slf4j
@Component
class FilmNotices {

    private final UserDirectory users;
    private final String siteUrl;
    private EmailSender email;

    FilmNotices(UserDirectory users,
                @Value("${booksmith.security.frontend-url:http://localhost:4200}") String siteUrl) {
        this.users = users;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
    }

    @Autowired(required = false)
    void setEmail(EmailSender email) {
        this.email = email;
    }

    /** Falha de e-mail só fica no log: o filme já está pronto (ou falhou) na tela da novela. */
    void finished(UUID ownerId, UUID bookId, String title, boolean ready) {
        if (email == null) {
            return;
        }
        try {
            users.email(ownerId).ifPresent(address -> {
                String locale = users.locale(ownerId).orElse(null);
                String kind = ready ? "novela.film.ready" : "novela.film.failed";
                String link = siteUrl + "/books/" + bookId + "/novela";
                email.sendNotice(address, AppMessages.get(locale, kind + ".title", title),
                        AppMessages.get(locale, kind + ".body", title, link));
            });
        } catch (RuntimeException e) {
            log.warn("Aviso do filme não saiu para userId {}: {}", ownerId, e.getMessage());
        }
    }
}
