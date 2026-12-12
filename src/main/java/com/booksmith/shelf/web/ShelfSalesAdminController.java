package com.booksmith.shelf.web;

import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.shelf.internal.ShelfSales;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Backoffice: as vendas recentes da Estante e o reembolso fora da regra automática (suporte). Fica na auditoria. */
@RestController
@RequestMapping("/api/v1/admin/shelf/sales")
@RequiredArgsConstructor
class ShelfSalesAdminController {

    private final ShelfSales sales;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    @GetMapping
    List<ShelfSales.SaleLine> recent() {
        currentStaff.require(StaffRole.SUPPORT);
        return sales.recentSales();
    }

    record RefundRequest(@Size(max = 300) String reason) {
    }

    @PostMapping("/{id}/refund")
    ShelfSales.Purchase refund(@PathVariable UUID id, @RequestBody(required = false) @Valid RefundRequest request) {
        currentStaff.require(StaffRole.SUPPORT);
        String reason = request == null ? null : request.reason();
        ShelfSales.Purchase purchase = sales.refundByStaff(id, reason);
        audit.record("shelf.sale.refund", id.toString(), reason);
        return purchase;
    }
}
