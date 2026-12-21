package com.booksmith.manuscript.web;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.internal.BookGroupService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * "Faz parte de" na tela do livro: avulso, ou num universo, série ou coleção. Fica nos manuscritos porque precisa
 * saber dos livros de cada agrupamento.
 */
@RestController
@RequestMapping("/api/v1/books/{bookId}/group")
@RequiredArgsConstructor
class BookGroupController {

    private final BookGroupService groups;
    private final CurrentUser currentUser;
    private final Entitlements entitlements;

    @GetMapping
    BookGroupService.Group get(@PathVariable UUID bookId) {
        return groups.group(currentUser.id(), bookId);
    }

    /**
     * {@code action}: {@code new} (o livro vira um agrupamento: {@code kind} e {@code name}), {@code join} (entra no
     * {@code groupId}) ou {@code leave} (volta a ser avulso). {@code copySheets}: fichas que vão junto quando o livro
     * sai de um agrupamento com outros livros.
     */
    @PutMapping
    BookGroupService.Group change(@PathVariable UUID bookId, @RequestBody GroupRequest request) {
        UUID ownerId = currentUser.id();
        return switch (request.action() == null ? "" : request.action()) {
            case "new" -> {
                entitlements.requireFeature(ownerId, entitlements.limits(ownerId).writerTools(),
                        "Universos, séries e coleções");
                yield groups.makeGroup(ownerId, bookId, request.kind(), request.name(), request.copySheets());
            }
            case "join" -> {
                if (request.groupId() == null) {
                    throw ApiException.unprocessable("group_required", "Escolha o agrupamento.");
                }
                groups.join(ownerId, bookId, request.groupId());
                yield groups.group(ownerId, bookId);
            }
            case "leave" -> groups.leave(ownerId, bookId, request.copySheets());
            default -> throw ApiException.unprocessable("group_action_invalid", "Ação desconhecida.");
        };
    }

    record GroupRequest(String action, String kind, String name, UUID groupId, List<UUID> copySheets) {
    }
}
