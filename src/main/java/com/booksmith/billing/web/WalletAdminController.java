package com.booksmith.billing.web;

import com.booksmith.billing.internal.WalletService;
import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.AuthenticatedStaff;
import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.identity.api.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Backoffice: os créditos de uma conta pelo e-mail e os créditos dados pela equipe (cortesia, compensação). */
@RestController
@RequestMapping("/api/v1/admin/wallet")
@RequiredArgsConstructor
class WalletAdminController {

    private final WalletService wallet;
    private final UserDirectory users;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    record AccountWallet(UUID userId, String email, long credits, List<WalletService.Entry> entries) {
    }

    record GrantRequest(String email, Long credits, String note) {
    }

    /** O balanço dos créditos nos últimos dias (só administradores: tem dinheiro). */
    @GetMapping("/summary")
    WalletService.Summary summary(@RequestParam(defaultValue = "30") int days) {
        currentStaff.require(StaffRole.ADMIN);
        return wallet.summary(days);
    }

    @GetMapping
    AccountWallet get(@RequestParam String email) {
        currentStaff.require(StaffRole.SUPPORT);
        return view(account(email), email);
    }

    @PostMapping("/grant")
    AccountWallet grant(@RequestBody GrantRequest request) {
        AuthenticatedStaff staff = currentStaff.require(StaffRole.SUPPORT);
        UUID userId = account(request.email());
        long credits = request.credits() == null ? 0 : request.credits();
        wallet.grant(userId, credits, request.note(), staff.id());
        audit.record("wallet.grant", userId.toString(), credits + " créditos");
        return view(userId, request.email());
    }

    private UUID account(String email) {
        return users.idByEmail(email == null ? "" : email).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "account_not_found", "Nenhuma conta com esse e-mail."));
    }

    private AccountWallet view(UUID userId, String email) {
        return new AccountWallet(userId, email.strip(), wallet.balance(userId), wallet.entries(userId, 50));
    }
}
