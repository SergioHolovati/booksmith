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

    private static final int MAX_QUERY = 120;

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
        // Buscar alguém também fica no registro da equipe (LGPD): a lista já mostra e-mail e nome
        String query = q.strip();
        if (query.length() > MAX_QUERY) {
            throw ApiException.unprocessable("account_query_too_long", "Busque com até " + MAX_QUERY + " caracteres.");
        }
        if (!query.isEmpty()) {
            audit.record("account.search", null, query);
        }
        return accounts.list(query, plan, sort, page, size);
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
