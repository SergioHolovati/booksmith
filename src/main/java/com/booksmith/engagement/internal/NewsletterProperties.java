package com.booksmith.engagement.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * A newsletter (01/01/2027).
 *
 * @param drafts    monta o rascunho sozinho a cada {@code everyDays} dias ({@code NEWSLETTER_DRAFTS})
 * @param everyDays de quanto em quanto tempo sai uma edição (14: quinzenal)
 * @param perSecond e-mails por segundo no envio (o Resend aceita 2 por segundo no plano padrão)
 * @param appUrl    o endereço do app, para os links do e-mail e o descadastro
 */
@ConfigurationProperties("booksmith.newsletter")
public record NewsletterProperties(boolean drafts, int everyDays, double perSecond, String appUrl) {

    public NewsletterProperties {
        everyDays = everyDays <= 0 ? 14 : everyDays;
        perSecond = perSecond <= 0 ? 2 : Math.min(perSecond, 10);
        appUrl = appUrl == null || appUrl.isBlank() ? "http://localhost:4200" : appUrl.replaceAll("/+$", "");
    }
}
