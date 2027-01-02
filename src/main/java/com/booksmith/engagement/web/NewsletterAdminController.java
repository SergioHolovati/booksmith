package com.booksmith.engagement.web;

import com.booksmith.billing.api.Plan;
import com.booksmith.engagement.internal.NewsletterService;
import com.booksmith.identity.api.AuthenticatedStaff;
import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.UUID;

/**
 * Backoffice > Newsletter: as edições, o rascunho (assunto, abertura e novidades em português e inglês; trocar as
 * dicas), a prévia por plano e idioma, o teste para o próprio e-mail e o envio (ou a retomada). Só administradores;
 * tudo vai para o registro da equipe.
 */
@RestController
@RequestMapping("/api/v1/admin/newsletter")
@RequiredArgsConstructor
class NewsletterAdminController {

    private final NewsletterService newsletter;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    record SendView(long recipients) {
    }

    @GetMapping
    NewsletterService.Overview overview() {
        currentStaff.require(StaffRole.ADMIN);
        return newsletter.overview();
    }

    @PostMapping("/draft")
    NewsletterService.Issue draft() {
        currentStaff.require(StaffRole.ADMIN);
        var issue = newsletter.createDraft();
        audit.record("newsletter.draft", issue.id().toString(), "#" + issue.number());
        return issue;
    }

    @GetMapping("/{id}")
    NewsletterService.Issue issue(@PathVariable UUID id) {
        currentStaff.require(StaffRole.ADMIN);
        return newsletter.issue(id);
    }

    @PutMapping("/{id}")
    NewsletterService.Issue update(@PathVariable UUID id, @RequestBody NewsletterService.Changes changes) {
        currentStaff.require(StaffRole.ADMIN);
        var issue = newsletter.update(id, changes);
        audit.record("newsletter.edit", id.toString(), "#" + issue.number());
        return issue;
    }

    @PostMapping("/{id}/tips")
    NewsletterService.Issue reshuffle(@PathVariable UUID id) {
        currentStaff.require(StaffRole.ADMIN);
        return newsletter.reshuffleTips(id);
    }

    /** @param plan como chega para quem está neste plano (as dicas de outro plano ganham "no plano X") */
    @GetMapping(value = "/{id}/preview", produces = MediaType.TEXT_HTML_VALUE)
    String preview(@PathVariable UUID id, @RequestParam(defaultValue = "pt-BR") String locale,
                   @RequestParam(defaultValue = "GRATIS") String plan) {
        currentStaff.require(StaffRole.ADMIN);
        Plan chosen = Arrays.stream(Plan.values()).filter(p -> p.name().equals(plan)).findFirst().orElse(Plan.GRATIS);
        return newsletter.preview(id, locale, chosen);
    }

    @PostMapping("/{id}/test")
    void test(@PathVariable UUID id, @RequestParam(defaultValue = "pt-BR") String locale) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.ADMIN);
        newsletter.sendTest(id, staff.email(), locale);
        audit.record("newsletter.test", id.toString(), locale);
    }

    @PostMapping("/{id}/send")
    SendView send(@PathVariable UUID id) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.ADMIN);
        long recipients = newsletter.send(id, staff.name());
        audit.record("newsletter.send", id.toString(), recipients + " contas");
        return new SendView(recipients);
    }
}
