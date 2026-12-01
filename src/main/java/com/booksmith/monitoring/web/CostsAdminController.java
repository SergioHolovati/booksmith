package com.booksmith.monitoring.web;

import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.monitoring.internal.CostReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Backoffice: o custo da operação (fornecedores de IA por uso, custos fixos do mês e saldos). Só administradores:
 * são números do negócio.
 */
@RestController
@RequestMapping("/api/v1/admin/costs")
@RequiredArgsConstructor
class CostsAdminController {

    private final CostReport costs;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    @GetMapping
    CostReport.Report report() {
        currentStaff.require(StaffRole.ADMIN);
        return costs.report();
    }

    /** {@code currency}: BRL ou USD; {@code amount}: o valor de um mês. */
    record FixedRequest(String name, BigDecimal amount, String currency, Boolean active) {
    }

    @PostMapping("/fixed")
    @ResponseStatus(HttpStatus.CREATED)
    CostReport.FixedCost addFixed(@RequestBody FixedRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        CostReport.FixedCost cost = costs.addFixed(request.name(), request.amount(), request.currency());
        audit.record("costs.fixed.add", cost.id().toString(), cost.name());
        return cost;
    }

    @PutMapping("/fixed/{id}")
    CostReport.FixedCost updateFixed(@PathVariable UUID id, @RequestBody FixedRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        CostReport.FixedCost cost = costs.updateFixed(id, request.name(), request.amount(), request.currency(),
                !Boolean.FALSE.equals(request.active()));
        audit.record("costs.fixed.update", id.toString(), cost.name());
        return cost;
    }

    @DeleteMapping("/fixed/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeFixed(@PathVariable UUID id) {
        currentStaff.require(StaffRole.ADMIN);
        costs.removeFixed(id);
        audit.record("costs.fixed.remove", id.toString(), null);
    }

    record RateRequest(@NotNull BigDecimal usdBrl) {
    }

    /** A cotação do dólar usada para mostrar tudo em reais. */
    @PutMapping("/rate")
    RateResponse setRate(@RequestBody @Valid RateRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        BigDecimal rate = costs.setRate(request.usdBrl());
        audit.record("costs.rate", null, rate.toPlainString());
        return new RateResponse(rate);
    }

    record RateResponse(BigDecimal usdBrl) {
    }
}
