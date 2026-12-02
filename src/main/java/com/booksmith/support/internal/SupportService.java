package com.booksmith.support.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.AuthenticatedUser;
import com.booksmith.identity.api.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pedidos de suporte (§20.6): guarda a mensagem com o contexto técnico, define a prioridade e abre o ticket na
 * ferramenta de atendimento. Texto sumido e privacidade (LGPD, responsáveis) têm prioridade alta.
 */
@Service
@RequiredArgsConstructor
public class SupportService {

    static final Set<String> CATEGORIES = Set.of("lost_text", "account", "import_export", "universe", "bug",
            "suggestion", "privacy", "other");
    static final Set<String> HIGH_PRIORITY = Set.of("lost_text", "privacy");
    static final int MAX_MESSAGE = 5_000;
    static final int MIN_MESSAGE = 10;
    /** Por pessoa, em 24 horas: mais que isso é quase sempre erro do app (envio repetido) ou abuso. */
    static final int MAX_PER_DAY = 10;
    /** Esperando a equipe. */
    public static final String OPEN = "open";
    /** A equipe respondeu; esperando a pessoa. */
    public static final String WAITING_USER = "waiting_user";
    public static final String RESOLVED = "resolved";

    private final SupportRequestRepository repository;
    private final SupportMessageRepository messages;
    private final SupportMailer mailer;
    private final HelpdeskGateway helpdesk;
    private final UserDirectory users;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    @Transactional
    public SupportRequest create(AuthenticatedUser user, String category, String message, SupportContext context) {
        if (category == null || !CATEGORIES.contains(category)) {
            throw ApiException.unprocessable("support_invalid", "Escolha o assunto do pedido.").withMessageKey("support_invalid.3");
        }
        String text = message == null ? "" : message.strip();
        if (text.length() < MIN_MESSAGE) {
            throw ApiException.unprocessable("support_invalid", "Conte um pouco mais do que aconteceu.").withMessageKey("support_invalid.2");
        }
        if (text.length() > MAX_MESSAGE) {
            throw ApiException.unprocessable("support_invalid",
                    "A mensagem passou de %d caracteres.".formatted(MAX_MESSAGE)).withMessageKey("support_invalid.1").withArgs(MAX_MESSAGE);
        }
        Instant dayAgo = Instant.now(clock).minus(Duration.ofDays(1));
        if (repository.countByUserIdAndCreatedAtAfter(user.id(), dayAgo) >= MAX_PER_DAY) {
            throw ApiException.unprocessable("too_many_support_requests",
                    "Você já enviou muitos pedidos hoje. A equipe responde todos pelo e-mail da conta.").withMessageKey("too_many_support_requests.1");
        }
        String email = users.email(user.id())
                .orElseThrow(() -> ApiException.unauthorized("Entre de novo para falar com o suporte."));
        SupportContext clean = (context == null ? SupportContext.empty() : context).clean();
        SupportRequest request = repository.save(SupportRequest.builder()
                .userId(user.id())
                .email(email)
                .category(category)
                .message(text)
                .context(jsonMapper.writeValueAsString(clean))
                .priority(HIGH_PRIORITY.contains(category) ? "high" : "normal")
                .build());
        request.setHelpdeskRef(helpdesk.open(request));
        return request;
    }

    @Transactional(readOnly = true)
    public List<SupportRequest> mine(UUID userId) {
        return repository.findTop50ByUserIdOrderByCreatedAtDesc(userId);
    }

    /** O pedido e a conversa, como a pessoa vê (sem as notas internas). De outra pessoa: 404. */
    @Transactional(readOnly = true)
    public Conversation conversation(UUID userId, UUID requestId) {
        SupportRequest request = own(userId, requestId);
        return new Conversation(request, messages.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(requestId));
    }

    /** A pessoa responde no pedido: volta a esperar a equipe (mesmo se estava resolvido) e a equipe é avisada. */
    @Transactional
    public Conversation reply(AuthenticatedUser user, UUID requestId, String body) {
        SupportRequest request = own(user.id(), requestId);
        String text = text(body);
        long today = messages.findAllByRequestIdOrderByCreatedAtAsc(requestId).stream()
                .filter(m -> SupportMessage.USER.equals(m.getAuthor()))
                .filter(m -> m.getCreatedAt() != null && m.getCreatedAt().isAfter(Instant.now(clock).minus(Duration.ofDays(1))))
                .count();
        if (today >= MAX_PER_DAY) {
            throw ApiException.unprocessable("too_many_support_requests",
                    "Você já mandou muitas mensagens hoje neste pedido. A equipe vai responder.").withMessageKey("too_many_support_requests.2");
        }
        messages.save(SupportMessage.builder().requestId(requestId).author(SupportMessage.USER).authorId(user.id())
                .body(text).internal(false).build());
        request.setStatus(OPEN);
        request.setLastActivityAt(Instant.now(clock));
        mailer.userReplied(request);
        return new Conversation(request, messages.findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(requestId));
    }

    private SupportRequest own(UUID userId, UUID requestId) {
        return repository.findById(requestId)
                .filter(r -> r.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("support_request_not_found", "Pedido não encontrado."));
    }

    /** Texto de uma mensagem da conversa: sem espaços nas pontas, de 1 a {@value #MAX_MESSAGE} caracteres. */
    static String text(String body) {
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw ApiException.unprocessable("support_invalid", "Escreva a mensagem.").withMessageKey("support_invalid.4");
        }
        if (text.length() > MAX_MESSAGE) {
            throw ApiException.unprocessable("support_invalid",
                    "A mensagem passou de %d caracteres.".formatted(MAX_MESSAGE)).withMessageKey("support_invalid.1").withArgs(MAX_MESSAGE);
        }
        return text;
    }

    /** Um pedido com a conversa. */
    public record Conversation(SupportRequest request, List<SupportMessage> messages) {
    }
}
