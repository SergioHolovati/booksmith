package com.booksmith.manuscript.web;

import com.booksmith.identity.api.CurrentStaff;
import com.booksmith.identity.api.StaffAudit;
import com.booksmith.identity.api.StaffRole;
import com.booksmith.manuscript.internal.OrnamentService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Backoffice > Ornamentos: os criados com IA por último e a biblioteca da casa (só administradores). */
@RestController
@RequestMapping("/api/v1/admin/ornaments")
@RequiredArgsConstructor
class OrnamentAdminController {

    private final OrnamentService ornaments;
    private final CurrentStaff currentStaff;
    private final StaffAudit audit;

    record HouseRequest(boolean house) {
    }

    @GetMapping
    List<OrnamentService.Ornament> recent(@RequestParam(defaultValue = "100") int limit) {
        currentStaff.require(StaffRole.ADMIN);
        return ornaments.recent(limit);
    }

    @PutMapping("/{id}/house")
    OrnamentService.Ornament house(@PathVariable UUID id, @RequestBody HouseRequest request) {
        currentStaff.require(StaffRole.ADMIN);
        var ornament = ornaments.setHouse(id, request.house());
        audit.record(request.house() ? "ornament.house" : "ornament.unhouse", id.toString(), ornament.name());
        return ornament;
    }
}
