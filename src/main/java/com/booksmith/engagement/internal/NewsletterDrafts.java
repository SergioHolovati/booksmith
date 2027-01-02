package com.booksmith.engagement.internal;

import com.booksmith.common.time.RunAlone;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Toda segunda às 8h (Brasília): se já passou o tempo da edição ({@code every-days}) e não há rascunho aberto, monta
 * o rascunho e avisa a equipe ({@code ALERT_EMAIL}) para revisar e enviar no backoffice. Nada sai sem a equipe enviar.
 */
@Slf4j
@Component
class NewsletterDrafts {

    private final NewsletterService newsletter;
    private final NewsletterProperties properties;
    private final EmailSender email;
    private final String alertEmail;
    private RunAlone runAlone;

    NewsletterDrafts(NewsletterService newsletter, NewsletterProperties properties, EmailSender email,
                     @Value("${booksmith.alerts.email:}") String alertEmail) {
        this.newsletter = newsletter;
        this.properties = properties;
        this.email = email;
        this.alertEmail = alertEmail;
    }

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    @Scheduled(cron = "0 0 8 * * MON", zone = "America/Sao_Paulo")
    void weekly() {
        if (!properties.drafts()) {
            return;
        }
        RunAlone.run(runAlone, "newsletter-rascunho", Duration.ofMinutes(10), this::run);
    }

    /** @return se montou um rascunho */
    boolean run() {
        if (!newsletter.due()) {
            return false;
        }
        var issue = newsletter.createDraft();
        if (!alertEmail.isBlank()) {
            try {
                email.sendNotice(alertEmail, "Newsletter #" + issue.number() + " pronta para revisar",
                        "O rascunho da newsletter #" + issue.number() + " está no backoffice, em Newsletter. "
                                + "Revise o assunto, a abertura e as novidades, mande um teste e envie.");
            } catch (RuntimeException e) {
                log.warn("Newsletter: não foi possível avisar a equipe do rascunho", e);
            }
        }
        return true;
    }
}
