package com.booksmith.billing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import com.booksmith.identity.api.UserDirectory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Compra de créditos por Pix (05/12/2026): a pessoa escolhe um pacote, recebe o QR code e o copia e cola; quando o
 * Asaas avisa que foi pago (webhook), os créditos e o bônus entram, uma vez só. Só maiores de idade com o CPF
 * conferido na Receita compram.
 */
@Slf4j
@Service
public class WalletTopups {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    private final JdbcClient jdbc;
    private final WalletService wallet;
    private final WalletProperties properties;
    private final UserDirectory users;
    private final PixGateway pix;
    private final Clock clock;
    private com.booksmith.notification.api.EmailSender email;

    @Autowired(required = false)
    void setEmail(com.booksmith.notification.api.EmailSender email) {
        this.email = email;
    }

    WalletTopups(JdbcClient jdbc, WalletService wallet, WalletProperties properties, UserDirectory users, Clock clock) {
        this.jdbc = jdbc;
        this.wallet = wallet;
        this.properties = properties;
        this.users = users;
        this.clock = clock;
        this.pix = switch (properties.provider()) {
            case "asaas" -> blank(properties.asaas().apiKey()) ? null : new AsaasPix(new AsaasApi(properties.asaas(), jdbc), clock);
            case "fake" -> new FakePix(clock);
            default -> null;
        };
        if (properties.enabled() && "asaas".equals(properties.provider())
                && (blank(properties.asaas().apiKey()) || blank(properties.asaas().baseUrl())
                || blank(properties.asaas().webhookToken()))) {
            throw new IllegalStateException("Créditos com Asaas exigem ASAAS_API_KEY, ASAAS_BASE_URL e ASAAS_WEBHOOK_TOKEN");
        }
    }

    /**
     * @param priceCents o preço do pacote (o que o Pix cobra)
     * @param pixImage   o QR code em PNG, base64 (null no Pix de teste)
     */
    public record Topup(UUID id, long priceCents, long credits, long bonusCredits, String status, String pixPayload,
                        String pixImage, Instant expiresAt, Instant createdAt, Instant paidAt) {
    }

    public boolean available() {
        return properties.enabled() && pix != null;
    }

    @Transactional
    public Topup create(UUID userId, long cents) {
        if (!available()) {
            throw ApiException.unprocessable("wallet_topup_off", "A compra de créditos ainda não está aberta.");
        }
        WalletService.Pack pack = wallet.packs().stream().filter(p -> p.priceCents() == cents).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("wallet_pack_invalid", "Escolha um dos pacotes de créditos."));
        if (!users.hasDocument(userId)) {
            throw ApiException.unprocessable("wallet_cpf_required", "Para pagar por Pix, complete o CPF no seu perfil.");
        }
        if (!users.documentAccepted(userId) || users.age(userId).orElse(0) < properties.minAge()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "wallet_adult_only",
                    "A compra de créditos é só para maiores de 18 anos com o CPF conferido.");
        }
        UserDirectory.Payer payer = users.payer(userId).orElseThrow(() ->
                ApiException.unprocessable("wallet_cpf_required", "Para pagar por Pix, complete o CPF no seu perfil."));
        UUID id = UUID.randomUUID();
        PixGateway.Charge charge = pix.create(userId, payer, cents, id);
        Instant now = Instant.now(clock);
        jdbc.sql("""
                        insert into billing.wallet_topups (id, user_id, amount_cents, credits, bonus_credits, status,
                                                           provider, provider_payment_id, pix_payload, pix_image,
                                                           expires_at, created_at)
                        values (:id, :user, :amount, :credits, :bonus, 'pending', :provider, :payment, :payload, :image,
                                :expires, :now)
                        """)
                .param("id", id).param("user", userId).param("amount", cents).param("credits", pack.credits())
                .param("bonus", pack.bonusCredits())
                .param("provider", pix.name()).param("payment", charge.paymentId()).param("payload", charge.payload())
                .param("image", charge.image())
                .param("expires", charge.expiresAt() == null ? null : Timestamp.from(charge.expiresAt()))
                .param("now", Timestamp.from(now)).update();
        log.info("Créditos: compra {} ({} créditos) criada para userId {}", id, pack.credits(), userId);
        return get(userId, id);
    }

    public Topup get(UUID userId, UUID id) {
        return jdbc.sql(SELECT + " where id = :id and user_id = :user").param("id", id).param("user", userId)
                .query((rs, row) -> map(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("wallet_topup_not_found", "Compra não encontrada."));
    }

    /** As compras ainda esperando o Pix (mais novas primeiro). */
    public List<Topup> pending(UUID userId) {
        return jdbc.sql(SELECT + " where user_id = :user and status = 'pending' and (expires_at is null or expires_at > :now)"
                        + " order by created_at desc limit 5")
                .param("user", userId).param("now", Timestamp.from(Instant.now(clock))).query((rs, row) -> map(rs)).list();
    }

    /** O token do webhook confere (comparação em tempo constante). */
    public boolean webhookTokenOk(String token) {
        String expected = properties.asaas().webhookToken();
        if (blank(expected) || token == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Quem recebeu os créditos e quantos entraram (com o bônus), para o aviso por e-mail. */
    public record Credited(UUID userId, long credits) {
    }

    /**
     * O Asaas avisou que a cobrança foi paga: os créditos e o bônus entram. Repetir o aviso não credita de novo.
     *
     * @return o que entrou agora (vazio se já tinha entrado ou a cobrança não é nossa)
     */
    @Transactional
    public java.util.Optional<Credited> paid(String paymentId, double value) {
        record Pending(UUID id, UUID userId, long amount, long credits, long bonus) {
        }
        Pending topup = jdbc.sql("""
                        update billing.wallet_topups set status = 'paid', paid_at = :now
                         where provider_payment_id = :payment and status <> 'paid'
                        returning id, user_id, amount_cents, credits, bonus_credits
                        """)
                .param("now", Timestamp.from(Instant.now(clock))).param("payment", paymentId)
                .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3),
                        rs.getLong(4), rs.getLong(5)))
                .optional().orElse(null);
        if (topup == null) {
            return java.util.Optional.empty();
        }
        long received = Math.round(value * 100);
        if (received < topup.amount()) {
            // Pagou menos do que o pacote: entram os créditos do que chegou, sem bônus, e fica no log para a equipe ver
            long partial = wallet.creditsFor(received);
            log.warn("Créditos: compra {} paga com {} centavos de {}", topup.id(), received, topup.amount());
            if (partial > 0) {
                wallet.credit(topup.userId(), partial, "topup", "pix", topup.id(), null, null);
            }
            return partial > 0 ? java.util.Optional.of(new Credited(topup.userId(), partial)) : java.util.Optional.empty();
        }
        wallet.credit(topup.userId(), topup.credits(), "topup", "pix", topup.id(), null, null);
        if (topup.bonus() > 0) {
            wallet.credit(topup.userId(), topup.bonus(), "grant", "bonus", topup.id(), null, null);
        }
        return java.util.Optional.of(new Credited(topup.userId(), topup.credits() + topup.bonus()));
    }

    /** O aviso de créditos que entraram, no idioma da conta (falha de e-mail não desfaz o crédito). */
    public void notifyPaid(Credited credited) {
        if (email == null) {
            return;
        }
        try {
            users.email(credited.userId()).ifPresent(address -> {
                String locale = users.locale(credited.userId()).orElse(null);
                email.sendNotice(address, com.booksmith.common.i18n.AppMessages.get(locale, "wallet.paid.title"),
                        com.booksmith.common.i18n.AppMessages.get(locale, "wallet.paid.body",
                                WalletService.count(credited.credits(), locale),
                                WalletService.count(wallet.balance(credited.userId()), locale)));
            });
        } catch (RuntimeException e) {
            log.warn("Aviso de créditos não saiu para userId {}: {}", credited.userId(), e.getMessage());
        }
    }

    /** Pix que venceu sem pagamento sai da lista de recargas esperando. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 600_000, initialDelay = 300_000)
    void expireOld() {
        RunAlone.run(runAlone, "creditos-pix-vencido", Duration.ofMinutes(5), this::expireOldHere);
    }

    private void expireOldHere() {
        int expired = jdbc.sql("""
                        update billing.wallet_topups set status = 'expired'
                         where status = 'pending' and expires_at is not null and expires_at < :now
                        """)
                .param("now", Timestamp.from(Instant.now(clock))).update();
        if (expired > 0) {
            log.info("Créditos: {} compras venceram sem pagamento", expired);
        }
    }

    /** A cobrança venceu ou foi apagada no Asaas. */
    /**
     * Pix estornado ou contestado depois de pago: a compra vira 'refunded' e os créditos dela (com o bônus) saem da
     * conta, até o que ainda resta. O que já foi gasto fica no log para a equipe.
     */
    @Transactional
    public void refunded(String paymentId) {
        record Paid(UUID id, UUID userId, long credits) {
        }
        Paid topup = jdbc.sql("""
                        update billing.wallet_topups set status = 'refunded'
                         where provider_payment_id = :payment and status = 'paid'
                        returning id, user_id, credits + bonus_credits
                        """)
                .param("payment", paymentId)
                .query((rs, i) -> new Paid(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3)))
                .optional().orElse(null);
        if (topup == null) {
            return;
        }
        long taken = wallet.takeBack(topup.userId(), topup.credits(), "estorno", topup.id());
        if (taken < topup.credits()) {
            log.warn("Créditos: compra {} estornada com {} créditos já usados", topup.id(), topup.credits() - taken);
        }
    }

    public void expired(String paymentId) {
        jdbc.sql("update billing.wallet_topups set status = 'expired' where provider_payment_id = :payment and status = 'pending'")
                .param("payment", paymentId).update();
    }

    private static final String SELECT = """
            select id, amount_cents, credits, bonus_credits, status, pix_payload, pix_image, expires_at, created_at,
                   paid_at
              from billing.wallet_topups""";

    private Topup map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Topup(rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getString(5),
                rs.getString(6), rs.getString(7), instant(rs.getTimestamp(8)), instant(rs.getTimestamp(9)),
                instant(rs.getTimestamp(10)));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
