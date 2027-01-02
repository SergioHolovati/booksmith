package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.Plan;
import com.booksmith.common.i18n.AppLocale;
import com.booksmith.engagement.internal.TipCatalog.Tip;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * As dicas do popup e as escolhas de cada conta: dicas ligadas (padrão) e newsletter (só com consentimento). O
 * descadastro pelo link do e-mail vem pelo token, sem login.
 */
@Service
@RequiredArgsConstructor
public class TipsService {

    public static final String SOURCE_POPUP = "popup";
    public static final String SOURCE_PROFILE = "profile";

    private final JdbcClient jdbc;
    private final Entitlements entitlements;

    /**
     * Uma dica como a pessoa vê.
     *
     * @param mine  o plano da pessoa tem; falso = de outro plano (o popup diz qual)
     * @param plan  o primeiro plano que tem (GRATIS, ESCRITOR, AUTOR ou AUTOR_PLUS)
     * @param help  o artigo da ajuda (slug) ou null
     */
    public record TipView(String id, String text, String help, boolean mine, String plan, String planLabel) {
    }

    /** As escolhas da conta. */
    public record Choices(boolean tips, boolean newsletter) {
    }

    /** As dicas no idioma, as do plano da pessoa primeiro (na ordem do catálogo), depois as dos outros planos. */
    public List<TipView> tips(UUID userId, String locale) {
        Plan plan = entitlements.plan(userId);
        boolean en = AppLocale.EN.equals(locale);
        return TipCatalog.TIPS.stream()
                .map(t -> view(t, plan, en))
                .sorted((a, b) -> Boolean.compare(b.mine(), a.mine()))
                .toList();
    }

    static TipView view(Tip tip, Plan plan, boolean en) {
        return new TipView(tip.id(), en ? tip.en() : tip.pt(), tip.help(), TipCatalog.includedIn(tip, plan),
                tip.from().name(), TipCatalog.label(tip.from(), en));
    }

    public Choices choices(UUID userId) {
        return jdbc.sql("select tips, newsletter from engagement.preferences where user_id = :user")
                .param("user", userId)
                .query((rs, n) -> new Choices(rs.getBoolean("tips"), rs.getBoolean("newsletter")))
                .optional().orElse(new Choices(true, false));
    }

    public Choices setTips(UUID userId, boolean enabled) {
        jdbc.sql("""
                        insert into engagement.preferences (user_id, tips) values (:user, :tips)
                        on conflict (user_id) do update set tips = excluded.tips, updated_at = now()
                        """)
                .param("user", userId).param("tips", enabled).update();
        return choices(userId);
    }

    /**
     * Liga ou desliga a newsletter. Ligar guarda quando e onde a pessoa aceitou (consentimento); desligar apaga a data.
     *
     * @param source {@code popup} ou {@code profile}
     */
    public Choices setNewsletter(UUID userId, boolean subscribed, String source) {
        String where = SOURCE_POPUP.equals(source) ? SOURCE_POPUP : SOURCE_PROFILE;
        jdbc.sql("""
                        insert into engagement.preferences (user_id, newsletter, newsletter_at, newsletter_source)
                        values (:user, :on, case when :on then now() end, case when :on then :source end)
                        on conflict (user_id) do update set newsletter = excluded.newsletter,
                            newsletter_at = excluded.newsletter_at, newsletter_source = excluded.newsletter_source,
                            updated_at = now()
                        """)
                .param("user", userId).param("on", subscribed).param("source", where).update();
        return choices(userId);
    }

    /** O descadastro pelo link do e-mail. @return se o token existia */
    public boolean unsubscribe(UUID token) {
        return jdbc.sql("""
                        update engagement.preferences set newsletter = false, newsletter_at = null,
                            newsletter_source = null, updated_at = now()
                        where unsubscribe_token = :token
                        """)
                .param("token", token).update() > 0;
    }

    /** O token de descadastro da conta (existe para quem aceitou a newsletter). */
    Optional<UUID> unsubscribeToken(UUID userId) {
        return jdbc.sql("select unsubscribe_token from engagement.preferences where user_id = :user")
                .param("user", userId).query(UUID.class).optional();
    }
}
