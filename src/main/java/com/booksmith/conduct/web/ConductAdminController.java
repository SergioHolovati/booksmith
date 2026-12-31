package com.booksmith.conduct.web;

import com.booksmith.common.conduct.ConductSignal;
import com.booksmith.common.error.ApiException;
import com.booksmith.conduct.internal.StrikeService;
import com.booksmith.identity.api.AuthenticatedStaff;
import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.identity.api.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Backoffice > Conduta: a fila de sugestões de strike (confirmar ou descartar), a situação de uma conta pelo e-mail,
 * dar e tirar strikes, banir e desbanir. Moderadores e administradores decidem strikes; banir direto e desbanir é só
 * do administrador. Tudo vai para o registro da equipe.
 */
@RestController
@RequestMapping("/api/v1/admin/conduct")
@RequiredArgsConstructor
class ConductAdminController {

    private final StrikeService strikes;
    private final UserDirectory users;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    /** @param reason o que a pessoa lê (vazio = o da sugestão); @param note anotação interna */
    record Decision(String reason, String note) {
    }

    /** @param kind moderation, policy, ai_abuse, refund_abuse ou other */
    record GiveRequest(String email, String kind, String reason, String note) {
    }

    record AccountRequest(String email, String reason) {
    }

    @GetMapping("/suggestions")
    List<StrikeService.Suggestion> suggestions() {
        currentStaff.require(StaffRole.MODERATOR, StaffRole.SUPPORT);
        return strikes.suggestions(200);
    }

    @GetMapping("/account")
    StrikeService.Standing account(@RequestParam String email) {
        currentStaff.require(StaffRole.MODERATOR, StaffRole.SUPPORT);
        return strikes.standing(userId(email));
    }

    @PostMapping("/strikes/{id}/confirm")
    StrikeService.Standing confirm(@PathVariable UUID id, @RequestBody(required = false) Decision decision) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.MODERATOR);
        StrikeService.Standing standing = strikes.confirm(id, decision == null ? null : decision.reason(),
                decision == null ? null : decision.note(), staff.id());
        audit.record("strike.confirm", id.toString(), standing.active() + "/" + standing.banAt()
                + (standing.ban() != null ? " banida" : ""));
        return standing;
    }

    @PostMapping("/strikes/{id}/dismiss")
    void dismiss(@PathVariable UUID id, @RequestBody(required = false) Decision decision) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.MODERATOR);
        strikes.dismiss(id, decision == null ? null : decision.note(), staff.id());
        audit.record("strike.dismiss", id.toString(), null);
    }

    @PostMapping("/strikes/{id}/remove")
    StrikeService.Standing remove(@PathVariable UUID id, @RequestBody(required = false) Decision decision) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.MODERATOR);
        StrikeService.Standing standing = strikes.remove(id, decision == null ? null : decision.note(), staff.id());
        audit.record("strike.remove", id.toString(), null);
        return standing;
    }

    @PostMapping("/strikes")
    StrikeService.Standing give(@RequestBody GiveRequest request) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.MODERATOR);
        UUID userId = userId(request.email());
        StrikeService.Standing standing = strikes.give(userId, kind(request.kind()), request.reason(), request.note(),
                staff.id());
        audit.record("strike.give", userId.toString(), standing.active() + "/" + standing.banAt()
                + (standing.ban() != null ? " banida" : ""));
        return standing;
    }

    @PostMapping("/ban")
    StrikeService.Standing ban(@RequestBody AccountRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        UUID userId = userId(request.email());
        StrikeService.Standing standing = strikes.ban(userId, request.reason());
        audit.record("account.ban", userId.toString(), null);
        return standing;
    }

    @PostMapping("/unban")
    StrikeService.Standing unban(@RequestBody AccountRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        UUID userId = userId(request.email());
        StrikeService.Standing standing = strikes.unban(userId);
        audit.record("account.unban", userId.toString(), null);
        return standing;
    }

    private UUID userId(String email) {
        if (email == null || email.isBlank()) {
            throw ApiException.unprocessable("account_email_required", "Informe o e-mail da conta.");
        }
        return users.idByEmail(email.strip()).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "account_not_found", "Nenhuma conta com esse e-mail."));
    }

    private static ConductSignal.Kind kind(String kind) {
        if (kind == null || kind.isBlank()) {
            return ConductSignal.Kind.OTHER;
        }
        String wanted = kind.strip().toUpperCase(Locale.ROOT);
        return java.util.Arrays.stream(ConductSignal.Kind.values())
                .filter(k -> k.name().equals(wanted))
                .findFirst()
                .orElseThrow(() -> ApiException.unprocessable("strike_kind_invalid", "Tipo de strike inválido."));
    }
}
