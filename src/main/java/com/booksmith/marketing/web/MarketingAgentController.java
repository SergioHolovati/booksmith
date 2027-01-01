package com.booksmith.marketing.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.marketing.internal.MarketingAgentService;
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

import java.util.UUID;

/** O agente de marketing do livro (só o autor): conversa, propostas e contatos. */
@RestController
@RequestMapping("/api/v1/books/{bookId}/marketing/agent")
@RequiredArgsConstructor
class MarketingAgentController {

    private final MarketingAgentService agent;
    private final CurrentUser currentUser;

    @GetMapping
    MarketingAgentService.Conversation conversation(@PathVariable UUID bookId) {
        return agent.conversation(currentUser.id(), bookId);
    }

    record MessageRequest(String text) {
    }

    /** O autor escreve; volta a resposta do agente (com as propostas, se houver). */
    @PostMapping("/messages")
    MarketingAgentService.ChatMessage send(@PathVariable UUID bookId, @RequestBody MessageRequest body) {
        return agent.send(currentUser.id(), bookId, body == null ? null : body.text());
    }

    @DeleteMapping("/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@PathVariable UUID bookId) {
        agent.clear(currentUser.id(), bookId);
    }

    @PostMapping("/actions/{actionId}/apply")
    MarketingAgentService.Action apply(@PathVariable UUID bookId, @PathVariable UUID actionId) {
        return agent.apply(currentUser.id(), bookId, actionId);
    }

    @PostMapping("/actions/{actionId}/dismiss")
    MarketingAgentService.Action dismiss(@PathVariable UUID bookId, @PathVariable UUID actionId) {
        return agent.dismiss(currentUser.id(), bookId, actionId);
    }

    record ContactStatus(String status) {
    }

    @PutMapping("/contacts/{contactId}/status")
    MarketingAgentService.Contact contactStatus(@PathVariable UUID bookId, @PathVariable UUID contactId,
                                                @RequestBody ContactStatus body) {
        return agent.setContactStatus(currentUser.id(), bookId, contactId, body == null ? null : body.status());
    }

    @DeleteMapping("/contacts/{contactId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeContact(@PathVariable UUID bookId, @PathVariable UUID contactId) {
        agent.removeContact(currentUser.id(), bookId, contactId);
    }
}
