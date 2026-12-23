package com.booksmith.support.web;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.support.internal.AccountDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Backoffice: todas as contas dos clientes, para o atendimento (23/12/2026). A lista com busca e filtro de plano, e o
 * resumo de uma conta. Atendentes e administradores; abrir o resumo vai para o registro da equipe (LGPD).
 */
@RestController
@RequestMapping("/api/v1/admin/accounts")
@RequiredArgsConstructor
class AccountAdminController {

    private final AccountDirectory accounts;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    @GetMapping
    AccountDirectory.Page list(@RequestParam(defaultValue = "") String q,
                               @RequestParam(defaultValue = "") String plan,
                               @RequestParam(defaultValue = "recent") String sort,
                               @RequestParam(defaultValue = "0") int page,
                               @RequestParam(defaultValue = "50") int size) {
        currentStaff.require(StaffRole.SUPPORT);
        return accounts.list(q, plan, sort, page, size);
    }

    @GetMapping("/{id}")
    AccountDirectory.Detail detail(@PathVariable UUID id) {
        currentStaff.require(StaffRole.SUPPORT);
        AccountDirectory.Detail detail = accounts.detail(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "account_not_found", "Nenhuma conta com esse e-mail."));
        audit.record("account.view", id.toString(), null);
        return detail;
    }
}
