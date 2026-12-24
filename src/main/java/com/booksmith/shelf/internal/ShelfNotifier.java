package com.booksmith.shelf.internal;

import com.booksmith.common.i18n.AppMessages;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Avisos por e-mail da Estante. Capítulo novo, para quem segue o autor: só obra pública; no máximo um aviso por obra
 * a cada 12 horas (quem lança vários capítulos seguidos não enche a caixa de ninguém); quem desligou não recebe.
 * Comentário novo, para o autor (ver {@link #commentAdded}). Os e-mails saem depois do commit, fora da requisição.
 */
@Slf4j
@Service
public class ShelfNotifier {

    static final Duration INTERVAL = Duration.ofHours(12);
    static final int MAX_RECIPIENTS = 1000;

    private final JdbcClient jdbc;
    private final UserDirectory users;
    private final EmailSender email;
    private final Clock clock;
    private final String siteUrl;
    private final Executor executor;

    @org.springframework.beans.factory.annotation.Autowired
    ShelfNotifier(JdbcClient jdbc, UserDirectory users, EmailSender email, Clock clock,
                  @Value("${booksmith.security.frontend-url:http://localhost:4200}") String siteUrl) {
        this(jdbc, users, email, clock, siteUrl, Executors.newVirtualThreadPerTaskExecutor());
    }

    ShelfNotifier(JdbcClient jdbc, UserDirectory users, EmailSender email, Clock clock, String siteUrl,
                  Executor executor) {
        this.jdbc = jdbc;
        this.users = users;
        this.email = email;
        this.clock = clock;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
        this.executor = executor;
    }

    /** O que o e-mail diz: a obra, quem escreveu, o primeiro capítulo novo e quantos são. */
    record NewChapters(UUID workId, String slug, String workTitle, String authorName, int firstNumber,
                       String firstTitle, int count) {
    }

    /**
     * Chamado na publicação (dentro da transação dela), com os capítulos que entraram agora. Decide se avisa (obra
     * pública, 12 horas desde o último aviso) e marca a hora; os e-mails vão depois do commit.
     */
    @Transactional
    public void chaptersAdded(UUID ownerId, NewChapters added) {
        List<UUID> followers = jdbc.sql("""
                        select f.follower_id from shelf.follows f
                          left join shelf.preferences p on p.user_id = f.follower_id
                         where f.author_id = :author and coalesce(p.chapter_emails, true)
                         limit :max
                        """)
                .param("author", ownerId).param("max", MAX_RECIPIENTS)
                .query(UUID.class).list();
        if (followers.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        int claimed = jdbc.sql("""
                        update shelf.works set last_notified_at = :now
                         where id = :id and visibility = 'public' and removed_at is null
                           and (last_notified_at is null or last_notified_at < :since)
                        """)
                .param("now", java.sql.Timestamp.from(now)).param("id", added.workId())
                .param("since", java.sql.Timestamp.from(now.minus(INTERVAL)))
                .update();
        if (claimed == 0) {
            return;
        }
        afterCommit(() -> send(followers, added));
    }

    void send(List<UUID> followers, NewChapters added) {
        int sent = 0;
        for (UUID follower : followers) {
            try {
                var address = users.email(follower);
                if (address.isPresent()) {
                    String locale = users.locale(follower).orElse(null);
                    email.sendNotice(address.get(), AppMessages.get(locale, "shelf.new_chapter.title", added.workTitle()),
                            message(added, locale));
                    sent++;
                }
            } catch (RuntimeException e) {
                log.warn("Aviso de capítulo novo não saiu para userId {}: {}", follower, e.getMessage());
            }
        }
        log.info("Aviso de capítulo novo da obra {}: {} e-mails", added.workId(), sent);
    }

    String message(NewChapters added) {
        return message(added, null);
    }

    /** O e-mail no idioma de quem segue ({@code en} ou português). */
    String message(NewChapters added, String locale) {
        String what = added.count() == 1 ? AppMessages.get(locale, "shelf.new_chapter.one")
                : AppMessages.get(locale, "shelf.new_chapter.many", added.count());
        return AppMessages.get(locale, "shelf.new_chapter.body", added.authorName(), what, added.workTitle(),
                added.firstTitle(), "%s/estante/obra/%s/%d".formatted(siteUrl, added.slug(), added.firstNumber()),
                siteUrl + "/estante/biblioteca");
    }

    /** Capítulo agendado que não saiu na hora: avisa o autor com o motivo e o link do painel de publicação. */
    public void scheduleFailed(UUID ownerId, UUID bookId, String workTitle, String reason) {
        executor.execute(() -> {
            try {
                users.email(ownerId).ifPresent(address -> {
                    String locale = users.locale(ownerId).orElse(null);
                    email.sendNotice(address, AppMessages.get(locale, "shelf.schedule_failed.title", workTitle),
                            AppMessages.get(locale, "shelf.schedule_failed.body", workTitle,
                                    reason == null ? "" : reason, siteUrl + "/books/" + bookId + "/publicar"));
                });
            } catch (RuntimeException e) {
                log.warn("Aviso de agenda que falhou não saiu para userId {}: {}", ownerId, e.getMessage());
            }
        });
    }

    /**
     * Comentário novo numa obra: avisa o autor por e-mail, no máximo uma vez a cada 12 horas por obra e só se ele já
     * viu os comentários desde o último aviso (quem não abriu não recebe outro). Não avisa comentário do próprio
     * autor nem quem desligou o aviso. O e-mail sai depois do commit.
     */
    @Transactional
    public void commentAdded(UUID chapterId, UUID commenterId) {
        record Target(UUID workId, UUID ownerId, UUID bookId, String title) {
        }
        Target target = jdbc.sql("""
                        select w.id, w.owner_id, w.book_id, w.title from shelf.chapters c
                          join shelf.works w on w.id = c.work_id
                         where c.id = :chapter
                        """)
                .param("chapter", chapterId)
                .query((rs, n) -> new Target(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                        rs.getObject("book_id", UUID.class), rs.getString("title")))
                .optional().orElse(null);
        if (target == null || target.ownerId().equals(commenterId) || !commentEmails(target.ownerId())) {
            return;
        }
        Instant now = Instant.now(clock);
        int claimed = jdbc.sql("""
                        update shelf.works set last_comment_notified_at = :now
                         where id = :id and removed_at is null
                           and (last_comment_notified_at is null
                                or (last_comment_notified_at < :since
                                    and comments_seen_at is not null and comments_seen_at > last_comment_notified_at))
                        """)
                .param("now", java.sql.Timestamp.from(now)).param("id", target.workId())
                .param("since", java.sql.Timestamp.from(now.minus(INTERVAL)))
                .update();
        if (claimed == 0) {
            return;
        }
        String link = siteUrl + "/books/" + target.bookId() + "/estante";
        Runnable send = () -> {
            try {
                String locale = users.locale(target.ownerId()).orElse(null);
                users.email(target.ownerId()).ifPresent(address -> email.sendNotice(address,
                        AppMessages.get(locale, "shelf.comments.title", target.title()),
                        commentMessage(target.title(), link, locale)));
            } catch (RuntimeException e) {
                log.warn("Aviso de comentário novo não saiu para userId {}: {}", target.ownerId(), e.getMessage());
            }
        };
        afterCommit(send);
    }

    String commentMessage(String workTitle, String link) {
        return commentMessage(workTitle, link, null);
    }

    String commentMessage(String workTitle, String link, String locale) {
        return AppMessages.get(locale, "shelf.comments.body", workTitle, link);
    }

    private void afterCommit(Runnable send) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executor.execute(send);
                }
            });
        } else {
            executor.execute(send);
        }
    }

    @Transactional(readOnly = true)
    public boolean commentEmails(UUID userId) {
        return jdbc.sql("select comment_emails from shelf.preferences where user_id = :user")
                .param("user", userId).query(Boolean.class).optional().orElse(true);
    }

    @Transactional
    public void setCommentEmails(UUID userId, boolean enabled) {
        jdbc.sql("""
                        insert into shelf.preferences (user_id, comment_emails, updated_at) values (:user, :enabled, now())
                        on conflict (user_id) do update set comment_emails = excluded.comment_emails, updated_at = now()
                        """)
                .param("user", userId).param("enabled", enabled).update();
    }

    @Transactional(readOnly = true)
    public boolean chapterEmails(UUID userId) {
        return jdbc.sql("select chapter_emails from shelf.preferences where user_id = :user")
                .param("user", userId).query(Boolean.class).optional().orElse(true);
    }

    @Transactional
    public void setChapterEmails(UUID userId, boolean enabled) {
        jdbc.sql("""
                        insert into shelf.preferences (user_id, chapter_emails, updated_at) values (:user, :enabled, now())
                        on conflict (user_id) do update set chapter_emails = excluded.chapter_emails, updated_at = now()
                        """)
                .param("user", userId).param("enabled", enabled).update();
    }
}
