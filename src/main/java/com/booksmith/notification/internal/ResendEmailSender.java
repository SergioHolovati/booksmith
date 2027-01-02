package com.booksmith.notification.internal;

import com.booksmith.common.i18n.AppLocale;
import com.booksmith.common.i18n.AppMessages;
import com.booksmith.notification.api.RecipientLocales;
import com.booksmith.notification.api.EmailSender;
import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.model.CreateEmailOptions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
class ResendEmailSender implements EmailSender {

    private static final String PASSWORD_RECOVERY_TEMPLATE = "password-recovery.html";
    private static final String EMAIL_VERIFICATION_TEMPLATE = "email-verification.html";
    private static final String SECURITY_NOTICE_TEMPLATE = "security-notice.html";
    private static final String MFA_CODE_TEMPLATE = "mfa-code.html";
    private static final String NOTICE_TEMPLATE = "notice.html";

    private final MailProperties properties;
    /** O idioma de quem recebe (o módulo de contas responde); sem resposta, português. */
    private final List<RecipientLocales> recipientLocales;

    @Override
    public void sendEmailVerification(String to, String code) {
        String locale = localeOf(to);
        send(to, AppMessages.get(locale, "subject.email_verification"),
                loadTemplate(locale, EMAIL_VERIFICATION_TEMPLATE, Map.of("token", code)));
    }

    @Override
    public void sendPasswordReset(String to, String resetLink) {
        String locale = localeOf(to);
        send(to, AppMessages.get(locale, "subject.password_reset"),
                loadTemplate(locale, PASSWORD_RECOVERY_TEMPLATE, Map.of("resetLink", resetLink)));
    }

    @Override
    public void sendMfaCode(String to, String code) {
        String locale = localeOf(to);
        send(to, AppMessages.get(locale, "subject.mfa_code"),
                loadTemplate(locale, MFA_CODE_TEMPLATE, Map.of("code", escape(code))));
    }

    @Override
    public void sendSecurityNotice(String to, String title, String message) {
        send(to, title + " | Booksmith", loadTemplate(localeOf(to), SECURITY_NOTICE_TEMPLATE,
                Map.of("title", escape(title), "message", escape(message))));
    }

    private String localeOf(String to) {
        return recipientLocales.stream().map(r -> r.localeOf(to)).flatMap(Optional::stream).findFirst()
                .orElse(AppLocale.PT);
    }

    /** O texto entra no HTML: o aparelho vem do User-Agent, que quem acessa escolhe. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    @Override
    public void sendNotice(String to, String title, String message) {
        send(to, title + " | Booksmith", loadTemplate(localeOf(to), NOTICE_TEMPLATE,
                Map.of("title", escape(title), "message", escape(message))));
    }

    @Override
    public void sendNewsletter(String to, String subject, String html, String unsubscribeUrl) {
        send(to, subject, html, Map.of("List-Unsubscribe", "<" + unsubscribeUrl + ">",
                "List-Unsubscribe-Post", "List-Unsubscribe=One-Click"));
    }

    private void send(String to, String subject, String html) {
        send(to, subject, html, Map.of());
    }

    private void send(String to, String subject, String html, Map<String, String> headers) {
        if (!properties.enabled()) {
            // Só em desenvolvimento: permite testar os fluxos sem provedor de e-mail
            log.info("E-mail desativado (booksmith.mail.enabled=false). Para: {} | Assunto: {}\n{}", to, subject, html);
            return;
        }

        var request = CreateEmailOptions.builder()
                .from(properties.from())
                .to(to)
                .subject(subject)
                .html(withHeader(html))
                .headers(headers)
                .build();
        try {
            new Resend(properties.resendApiKey()).emails().send(request);
        } catch (ResendException e) {
            throw new IllegalStateException("Falha ao enviar e-mail", e);
        }
    }

    /** O logo e o nome no topo de todo e-mail (tabela e estilo em linha: é o que os leitores de e-mail aceitam). */
    String withHeader(String html) {
        if (properties.logoUrl() == null || properties.logoUrl().isBlank()) {
            return html;
        }
        return "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" style=\"margin:0 0 16px\"><tr>"
                + "<td style=\"padding-right:10px\"><img src=\"" + escape(properties.logoUrl())
                + "\" width=\"40\" height=\"40\" alt=\"\" style=\"display:block;border-radius:9px\"></td>"
                + "<td style=\"font:bold 20px Arial,sans-serif;color:#111\">Booksmith</td></tr></table>" + html;
    }

    /** O modelo no idioma: {@code email-templates/en/} para inglês, {@code email-templates/} para português. */
    private static String loadTemplate(String locale, String name, Map<String, String> values) {
        String templatePath = (AppLocale.EN.equals(locale) ? "email-templates/en/" : "email-templates/") + name;
        try {
            String html = new ClassPathResource(templatePath).getContentAsString(StandardCharsets.UTF_8);
            for (var entry : values.entrySet()) {
                html = html.replace("{{" + entry.getKey() + "}}", entry.getValue());
            }
            return html;
        } catch (IOException e) {
            throw new UncheckedIOException("Template de e-mail não encontrado: " + templatePath, e);
        }
    }
}
