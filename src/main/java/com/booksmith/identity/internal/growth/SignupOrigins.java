package com.booksmith.identity.internal.growth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Medição do começo, sem pixel nem rastreador de anúncio: de onde veio cada cadastro (os parâmetros utm do link) e
 * quais contas são da equipe ou de teste (ficam fora do funil). Só a origem do link; nada do texto do autor.
 */
@Slf4j
@Service
public class SignupOrigins {

    static final int MAX_VALUE = 80;
    /** Depois do cadastro, até quando o app ainda pode mandar a origem (o login com Google volta logo). */
    static final Duration WINDOW = Duration.ofDays(2);
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N} ._+-]+");

    /** Os três parâmetros do link; qualquer um pode faltar. */
    public record Origin(String source, String campaign, String content) {

        static final Origin NONE = new Origin(null, null, null);

        /** Limpa cada valor: só letras, números, espaço, ponto, hífen, + e _, até 80 caracteres; o resto vira nulo. */
        public Origin cleaned() {
            return new Origin(clean(source), clean(campaign), clean(content));
        }

        boolean empty() {
            return source == null && campaign == null && content == null;
        }
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    private final List<UUID> internalUsers;

    public SignupOrigins(JdbcClient jdbc, Clock clock,
                         @Value("${booksmith.metrics.internal-users:}") String internalUsers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.internalUsers = parseIds(internalUsers);
    }

    /** Guarda a origem do cadastro, se veio de um link com utm. Uma vez só: a primeira fica. */
    @Transactional
    public void record(UUID userId, Origin origin) {
        Origin clean = origin == null ? Origin.NONE : origin.cleaned();
        if (userId == null || clean.empty()) {
            return;
        }
        jdbc.sql("""
                        insert into identity.signup_origins (user_id, utm_source, utm_campaign, utm_content)
                        values (:user, :source, :campaign, :content)
                        on conflict (user_id) do nothing
                        """)
                .param("user", userId).param("source", clean.source()).param("campaign", clean.campaign())
                .param("content", clean.content()).update();
    }

    /**
     * A origem mandada pelo app depois do login (o cadastro pelo Google não passa pelo formulário). Só vale para conta
     * criada há pouco ({@link #WINDOW}); depois disso, é ignorada.
     */
    @Transactional
    public void recordAfterLogin(UUID userId, Origin origin) {
        Instant since = Instant.now(clock).minus(WINDOW);
        boolean recent = jdbc.sql("select exists(select 1 from identity.users where id = :id and created_at >= :since)")
                .param("id", userId).param("since", Timestamp.from(since)).query(Boolean.class).single();
        if (recent) {
            record(userId, origin);
        }
    }

    /** Na subida: marca como internas as contas da lista (o dono, a equipe, quem testa). */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void markInternal() {
        if (internalUsers.isEmpty()) {
            return;
        }
        int marked = jdbc.sql("update identity.users set internal = true where id in (:ids) and not internal")
                .param("ids", internalUsers).update();
        if (marked > 0) {
            log.info("Medição: {} conta(s) marcada(s) como interna(s)", marked);
        }
    }

    static List<UUID> parseIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .flatMap(s -> {
                    try {
                        return java.util.stream.Stream.of(UUID.fromString(s));
                    } catch (IllegalArgumentException e) {
                        log.warn("Medição: id de conta interna inválido ignorado");
                        return java.util.stream.Stream.empty();
                    }
                })
                .toList();
    }

    static String clean(String value) {
        if (value == null) {
            return null;
        }
        String text = value.strip();
        if (text.isEmpty() || !ALLOWED.matcher(text).matches()) {
            return null;
        }
        return text.length() <= MAX_VALUE ? text : text.substring(0, MAX_VALUE);
    }
}
