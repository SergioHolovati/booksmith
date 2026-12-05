package com.booksmith.billing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Recarga do saldo por Pix (05/12/2026): a pessoa escolhe um pacote, recebe o QR code e o copia e cola; quando o
 * Asaas avisa que foi pago (webhook), o valor e o bônus entram no saldo, uma vez só. Só maiores de idade com o CPF
 * conferido na Receita recarregam.
 */
@Slf4j
@Service
public class WalletTopups {

    private final JdbcClient jdbc;
    private final WalletService wallet;
    private final WalletProperties properties;
    private final UserDirectory users;
    private final PixGateway pix;
    private final Clock clock;

    WalletTopups(JdbcClient jdbc, WalletService wallet, WalletProperties properties, UserDirectory users, Clock clock) {
        this.jdbc = jdbc;
        this.wallet = wallet;
        this.properties = properties;
        this.users = users;
        this.clock = clock;
        this.pix = switch (properties.provider()) {
            case "asaas" -> blank(properties.asaas().apiKey()) ? null : new AsaasPix(properties.asaas(), jdbc, clock);
            case "fake" -> new FakePix(clock);
            default -> null;
        };
        if (properties.enabled() && "asaas".equals(properties.provider())
                && (blank(properties.asaas().apiKey()) || blank(properties.asaas().baseUrl())
                || blank(properties.asaas().webhookToken()))) {
            throw new IllegalStateException("Saldo com Asaas exige ASAAS_API_KEY, ASAAS_BASE_URL e ASAAS_WEBHOOK_TOKEN");
        }
    }

    /**
     * @param pixImage o QR code em PNG, base64 (null no Pix de teste)
     */
    public record Topup(UUID id, long amountCents, long bonusCents, String status, String pixPayload, String pixImage,
                        Instant expiresAt, Instant createdAt, Instant paidAt) {
    }

    public boolean available() {
        return properties.enabled() && pix != null;
    }

    @Transactional
    public Topup create(UUID userId, long cents) {
        if (!available()) {
            throw ApiException.unprocessable("wallet_topup_off", "A recarga ainda não está aberta.");
        }
        WalletService.Pack pack = wallet.packs().stream().filter(p -> p.cents() == cents).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("wallet_pack_invalid", "Escolha um dos valores de recarga."));
        if (!users.ageVerified(userId) || users.age(userId).orElse(0) < properties.minAge()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "wallet_adult_only",
                    "A recarga é só para maiores de 18 anos com o CPF conferido.");
        }
        UserDirectory.Payer payer = users.payer(userId).orElseThrow(() ->
                ApiException.unprocessable("wallet_cpf_required", "Para pagar por Pix, complete o CPF no seu perfil."));
        UUID id = UUID.randomUUID();
        PixGateway.Charge charge = pix.create(userId, payer, cents, id);
        Instant now = Instant.now(clock);
        jdbc.sql("""
                        insert into billing.wallet_topups (id, user_id, amount_cents, bonus_cents, status, provider,
                                                           provider_payment_id, pix_payload, pix_image, expires_at, created_at)
                        values (:id, :user, :amount, :bonus, 'pending', :provider, :payment, :payload, :image, :expires, :now)
                        """)
                .param("id", id).param("user", userId).param("amount", cents).param("bonus", pack.bonusCents())
                .param("provider", pix.name()).param("payment", charge.paymentId()).param("payload", charge.payload())
                .param("image", charge.image())
                .param("expires", charge.expiresAt() == null ? null : Timestamp.from(charge.expiresAt()))
                .param("now", Timestamp.from(now)).update();
        log.info("Saldo: recarga {} de {} centavos criada para userId {}", id, cents, userId);
        return get(userId, id);
    }

    public Topup get(UUID userId, UUID id) {
        return jdbc.sql(SELECT + " where id = :id and user_id = :user").param("id", id).param("user", userId)
                .query(this::map).optional()
                .orElseThrow(() -> ApiException.notFound("wallet_topup_not_found", "Recarga não encontrada."));
    }

    /** As recargas ainda esperando o Pix (mais novas primeiro). */
    public List<Topup> pending(UUID userId) {
        return jdbc.sql(SELECT + " where user_id = :user and status = 'pending' and (expires_at is null or expires_at > :now)"
                        + " order by created_at desc limit 5")
                .param("user", userId).param("now", Timestamp.from(Instant.now(clock))).query(this::map).list();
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

    /**
     * O Asaas avisou que a cobrança foi paga: o valor e o bônus entram no saldo. Repetir o aviso não credita de novo.
     *
     * @return se creditou agora
     */
    @Transactional
    public boolean paid(String paymentId, double value) {
        record Pending(UUID id, UUID userId, long amount, long bonus) {
        }
        Pending topup = jdbc.sql("""
                        update billing.wallet_topups set status = 'paid', paid_at = :now
                         where provider_payment_id = :payment and status <> 'paid'
                        returning id, user_id, amount_cents, bonus_cents
                        """)
                .param("now", Timestamp.from(Instant.now(clock))).param("payment", paymentId)
                .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3),
                        rs.getLong(4)))
                .optional().orElse(null);
        if (topup == null) {
            return false;
        }
        long received = Math.round(value * 100);
        if (received < topup.amount()) {
            // Pagou menos do que a recarga: entra só o que chegou, sem bônus, e fica no log para a equipe ver
            log.warn("Saldo: recarga {} paga com {} centavos de {}", topup.id(), received, topup.amount());
            wallet.credit(topup.userId(), received, "topup", "pix", topup.id(), null, null);
            return true;
        }
        wallet.credit(topup.userId(), topup.amount(), "topup", "pix", topup.id(), null, null);
        if (topup.bonus() > 0) {
            wallet.credit(topup.userId(), topup.bonus(), "grant", "bonus", topup.id(), null, null);
        }
        return true;
    }

    /** A cobrança venceu ou foi apagada no Asaas. */
    public void expired(String paymentId) {
        jdbc.sql("update billing.wallet_topups set status = 'expired' where provider_payment_id = :payment and status = 'pending'")
                .param("payment", paymentId).update();
    }

    private static final String SELECT = """
            select id, amount_cents, bonus_cents, status, pix_payload, pix_image, expires_at, created_at, paid_at
              from billing.wallet_topups""";

    private Topup map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Topup(rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                rs.getString(6), instant(rs.getTimestamp(7)), instant(rs.getTimestamp(8)), instant(rs.getTimestamp(9)));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
