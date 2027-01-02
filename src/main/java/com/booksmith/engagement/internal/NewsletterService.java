package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.Plan;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.i18n.AppLocale;
import com.booksmith.engagement.internal.TipCatalog.Tip;
import com.booksmith.identity.api.AccountBans;
import com.booksmith.identity.api.UserDirectory;
import com.booksmith.notification.api.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A newsletter quinzenal (01/01/2027). A cada {@code every-days} dias sai um rascunho com 4 dicas (3 de todos os
 * planos e 1 de plano pago, as menos usadas nas edições anteriores), uma abertura padrão e o desafio do mês. A equipe
 * revisa no backoffice (assunto, abertura, novidades, em português e inglês), manda um teste para si e envia. O envio
 * roda em segundo plano, no ritmo do Resend, e guarda quem recebeu: se parar no meio, "Retomar" manda só para quem
 * faltou. Só vai para quem aceitou receber e não está banido; cada e-mail leva o descadastro em um clique.
 */
@Slf4j
@Service
public class NewsletterService {

    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    static final int FREE_TIPS = 3;
    static final int PAID_TIPS = 1;

    private final JdbcClient jdbc;
    private final EmailSender email;
    private final UserDirectory users;
    private final Entitlements entitlements;
    private final NewsletterProperties properties;
    private final JsonMapper json;
    private AccountBans bans;
    private Clock clock = Clock.system(ZONE);

    NewsletterService(JdbcClient jdbc, EmailSender email, UserDirectory users, Entitlements entitlements,
                      NewsletterProperties properties, JsonMapper json) {
        this.jdbc = jdbc;
        this.email = email;
        this.users = users;
        this.entitlements = entitlements;
        this.properties = properties;
        this.json = json;
    }

    @Autowired(required = false)
    void setBans(AccountBans bans) {
        this.bans = bans;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    /** Uma edição, como o backoffice mostra. */
    public record Issue(UUID id, int number, String subjectPt, String introPt, String newsPt, String subjectEn,
                        String introEn, String newsEn, List<String> tips, String status, Instant createdAt,
                        Instant sentAt, String sentBy, long delivered, long failed) {
    }

    /** O que a equipe muda no rascunho (null = não muda). */
    public record Changes(String subjectPt, String introPt, String newsPt, String subjectEn, String introEn,
                          String newsEn) {
    }

    /** As edições, a mais nova primeiro, e quantas contas recebem hoje. */
    public record Overview(long subscribers, List<Issue> issues) {
    }

    public Overview overview() {
        long subscribers = jdbc.sql("select count(*) from engagement.preferences where newsletter")
                .query(Long.class).single();
        List<Issue> issues = jdbc.sql(SELECT + " order by i.number desc limit 50")
                .query((rs, n) -> mapIssue(rs)).list();
        return new Overview(subscribers, issues);
    }

    public Issue issue(UUID id) {
        return jdbc.sql(SELECT + " where i.id = :id").param("id", id).query((rs, n) -> mapIssue(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("newsletter_not_found", "Edição não encontrada."));
    }

    private static final String SELECT = """
            select i.*, (select count(*) from engagement.newsletter_deliveries d
                         where d.issue_id = i.id and d.error is null) as delivered,
                        (select count(*) from engagement.newsletter_deliveries d
                         where d.issue_id = i.id and d.error is not null) as failed
            from engagement.newsletter_issues i""";

    private Issue mapIssue(java.sql.ResultSet rs) throws java.sql.SQLException {
        var sent = rs.getTimestamp("sent_at");
        return new Issue(rs.getObject("id", UUID.class), rs.getInt("number"), rs.getString("subject_pt"),
                rs.getString("intro_pt"), rs.getString("news_pt"), rs.getString("subject_en"),
                rs.getString("intro_en"), rs.getString("news_en"), tipIds(rs.getString("tips")),
                rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                sent == null ? null : sent.toInstant(), rs.getString("sent_by"), rs.getLong("delivered"),
                rs.getLong("failed"));
    }

    private List<String> tipIds(String raw) {
        List<String> ids = new ArrayList<>();
        json.readTree(raw).forEach(node -> ids.add(node.asString()));
        return ids;
    }

    // ---- Rascunho ----

    /** O rascunho da próxima edição; se já há um rascunho, devolve ele. */
    public Issue createDraft() {
        Optional<UUID> open = jdbc.sql("select id from engagement.newsletter_issues where status = 'draft'")
                .query(UUID.class).optional();
        if (open.isPresent()) {
            return issue(open.get());
        }
        int number = jdbc.sql("select coalesce(max(number), 0) + 1 from engagement.newsletter_issues")
                .query(Integer.class).single();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into engagement.newsletter_issues (id, number, subject_pt, intro_pt, subject_en, intro_en,
                            tips)
                        values (:id, :number, :subjectPt, :introPt, :subjectEn, :introEn, cast(:tips as jsonb))
                        """)
                .param("id", id).param("number", number)
                .param("subjectPt", "Dicas do Booksmith #" + number)
                .param("introPt", "Olá! Separamos algumas coisas que o Booksmith faz e que pouca gente conhece. "
                        + "Boa escrita!")
                .param("subjectEn", "Booksmith tips #" + number)
                .param("introEn", "Hi! Here are a few things Booksmith can do that not many people know about. "
                        + "Happy writing!")
                .param("tips", json.writeValueAsString(pickTips()))
                .update();
        log.info("Newsletter: rascunho da edição {} criado", number);
        return issue(id);
    }

    /** Há uma edição para montar? Sem rascunho aberto e a última foi criada há {@code every-days - 1} dias ou mais. */
    boolean due() {
        return jdbc.sql("""
                        select not exists (select 1 from engagement.newsletter_issues where status <> 'sent')
                           and coalesce((select max(created_at) from engagement.newsletter_issues), 'epoch')
                               <= :limit
                        """)
                .param("limit", java.sql.Timestamp.from(Instant.now(clock)
                        .minus(java.time.Duration.ofDays(properties.everyDays() - 1L))))
                .query(Boolean.class).single();
    }

    /** As dicas da edição: as menos usadas nas edições anteriores, 3 de todos os planos e 1 de plano pago. */
    List<String> pickTips() {
        Map<String, Integer> uses = new HashMap<>();
        jdbc.sql("select tips from engagement.newsletter_issues").query(String.class).list()
                .forEach(raw -> tipIds(raw).forEach(id -> uses.merge(id, 1, Integer::sum)));
        return pickTips(uses);
    }

    static List<String> pickTips(Map<String, Integer> uses) {
        Comparator<Tip> leastUsed = Comparator.comparingInt(t -> uses.getOrDefault(t.id(), 0));
        List<String> picked = new ArrayList<>();
        TipCatalog.TIPS.stream().filter(t -> t.from() == Plan.GRATIS).sorted(leastUsed).limit(FREE_TIPS)
                .forEach(t -> picked.add(t.id()));
        TipCatalog.TIPS.stream().filter(t -> t.from() != Plan.GRATIS).sorted(leastUsed).limit(PAID_TIPS)
                .forEach(t -> picked.add(t.id()));
        return picked;
    }

    public Issue update(UUID id, Changes changes) {
        requireStatus(id, "draft");
        jdbc.sql("""
                        update engagement.newsletter_issues set
                            subject_pt = coalesce(:subjectPt, subject_pt), intro_pt = coalesce(:introPt, intro_pt),
                            news_pt = coalesce(:newsPt, news_pt), subject_en = coalesce(:subjectEn, subject_en),
                            intro_en = coalesce(:introEn, intro_en), news_en = coalesce(:newsEn, news_en)
                        where id = :id
                        """)
                .param("id", id)
                .param("subjectPt", subject(changes.subjectPt())).param("introPt", clip(changes.introPt(), 3_000))
                .param("newsPt", clip(changes.newsPt(), 5_000))
                .param("subjectEn", subject(changes.subjectEn())).param("introEn", clip(changes.introEn(), 3_000))
                .param("newsEn", clip(changes.newsEn(), 5_000))
                .update();
        return issue(id);
    }

    /** Troca as dicas do rascunho por outras (as menos usadas, sem repetir as de agora). */
    public Issue reshuffleTips(UUID id) {
        requireStatus(id, "draft");
        Issue current = issue(id);
        Map<String, Integer> uses = new HashMap<>();
        jdbc.sql("select tips from engagement.newsletter_issues").query(String.class).list()
                .forEach(raw -> tipIds(raw).forEach(t -> uses.merge(t, 1, Integer::sum)));
        current.tips().forEach(t -> uses.merge(t, 100, Integer::sum));
        jdbc.sql("update engagement.newsletter_issues set tips = cast(:tips as jsonb) where id = :id")
                .param("id", id).param("tips", json.writeValueAsString(pickTips(uses))).update();
        return issue(id);
    }

    private static String subject(String value) {
        if (value == null) {
            return null;
        }
        String clean = value.strip();
        if (clean.isEmpty()) {
            throw ApiException.unprocessable("newsletter_subject", "O assunto não pode ficar vazio.");
        }
        return clean.length() > 150 ? clean.substring(0, 150) : clean;
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        String clean = value.strip();
        return clean.length() > max ? clean.substring(0, max) : clean;
    }

    private void requireStatus(UUID id, String... allowed) {
        String status = issue(id).status();
        if (!List.of(allowed).contains(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "newsletter_status",
                    "Esta edição já foi enviada (ou está sendo enviada) e não muda mais.");
        }
    }

    // ---- Ver e enviar ----

    /** O HTML da edição como chega para uma conta do plano e idioma dados (o descadastro leva a um exemplo). */
    public String preview(UUID id, String locale, Plan plan) {
        return html(issue(id), AppLocale.EN.equals(locale), plan == null ? Plan.GRATIS : plan,
                properties.appUrl() + "/api/v1/newsletter/unsubscribe?token=exemplo");
    }

    private String html(Issue issue, boolean en, Plan plan, String unsubscribeUrl) {
        List<Tip> tips = issue.tips().stream().map(TipCatalog::find).flatMap(Optional::stream).toList();
        var content = new NewsletterRenderer.Content(en ? issue.introEn() : issue.introPt(),
                en ? issue.newsEn() : issue.newsPt(), tips);
        return NewsletterRenderer.render(content, en, plan, LocalDate.now(clock), properties.appUrl(),
                unsubscribeUrl);
    }

    /** Manda a edição só para o e-mail de quem está na equipe, para conferir antes. */
    public void sendTest(UUID id, String to, String locale) {
        Issue issue = issue(id);
        boolean en = AppLocale.EN.equals(locale);
        email.sendNewsletter(to, "[Teste] " + (en ? issue.subjectEn() : issue.subjectPt()),
                html(issue, en, Plan.GRATIS, properties.appUrl() + "/api/v1/newsletter/unsubscribe?token=teste"),
                properties.appUrl() + "/api/v1/newsletter/unsubscribe?token=teste");
    }

    /**
     * Começa (ou retoma) o envio em segundo plano.
     *
     * @return quantas contas vão receber
     */
    public long send(UUID id, String staffName) {
        requireStatus(id, "draft", "sending");
        jdbc.sql("""
                        update engagement.newsletter_issues set status = 'sending', sent_by = coalesce(sent_by, :by)
                        where id = :id
                        """)
                .param("id", id).param("by", staffName).update();
        List<UUID> pending = pendingRecipients(id);
        Thread.ofVirtual().name("newsletter-" + id).start(() -> deliver(id, pending));
        return pending.size();
    }

    List<UUID> pendingRecipients(UUID id) {
        return jdbc.sql("""
                        select p.user_id from engagement.preferences p
                        where p.newsletter and not exists (select 1 from engagement.newsletter_deliveries d
                            where d.issue_id = :id and d.user_id = p.user_id and d.error is null)
                        order by p.newsletter_at
                        """)
                .param("id", id).query(UUID.class).list();
    }

    /** Manda para cada conta, no ritmo do Resend; uma falha fica anotada e não para as outras. */
    void deliver(UUID id, List<UUID> recipients) {
        Issue issue = issue(id);
        long pause = Math.round(1_000 / properties.perSecond());
        int sent = 0;
        for (UUID userId : recipients) {
            String error = deliverOne(issue, userId);
            jdbc.sql("""
                            insert into engagement.newsletter_deliveries (issue_id, user_id, error) values (:id, :user, :error)
                            on conflict (issue_id, user_id) do update set error = excluded.error, sent_at = now()
                            """)
                    .param("id", id).param("user", userId).param("error", error).update();
            if (error == null) {
                sent++;
            }
            pause(pause);
        }
        jdbc.sql("update engagement.newsletter_issues set status = 'sent', sent_at = now() where id = :id")
                .param("id", id).update();
        log.info("Newsletter: edição {} enviada para {} de {} contas", issue.number(), sent, recipients.size());
    }

    private String deliverOne(Issue issue, UUID userId) {
        if (bans != null && bans.banned(userId)) {
            return "banida";
        }
        Optional<String> to = users.email(userId);
        Optional<UUID> token = jdbc.sql("""
                        select unsubscribe_token from engagement.preferences where user_id = :user and newsletter
                        """)
                .param("user", userId).query(UUID.class).optional();
        if (to.isEmpty() || token.isEmpty()) {
            return "sem e-mail ou descadastrada";
        }
        boolean en = users.locale(userId).map(AppLocale.EN::equals).orElse(false);
        String unsubscribe = properties.appUrl() + "/api/v1/newsletter/unsubscribe?token=" + token.get();
        try {
            email.sendNewsletter(to.get(), en ? issue.subjectEn() : issue.subjectPt(),
                    html(issue, en, entitlements.plan(userId), unsubscribe), unsubscribe);
            return null;
        } catch (RuntimeException e) {
            log.warn("Newsletter: falha ao enviar a edição {} para userId {}", issue.number(), userId, e);
            return clip(String.valueOf(e.getMessage()), 300);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
