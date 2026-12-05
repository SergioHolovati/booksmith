package com.booksmith.novela.internal;

import com.booksmith.common.crypto.SecretBox;
import com.booksmith.common.error.ApiException;
import com.booksmith.novela.internal.video.VideoModel;
import com.booksmith.novela.internal.video.VideoProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * De onde sai o crédito do vídeo de cada autor: a chave da fal.ai dele (guardada criptografada) ou, para as contas da
 * casa ({@code NOVELA_VIDEO_HOUSE_USERS}), a do Booksmith. Sem nenhuma das duas, o vídeo pede a chave.
 */
@Slf4j
@Service
public class VideoKeys {

    /** Formato das chaves da fal.ai ("id:segredo"); só para recusar lixo antes de consultar. */
    static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_\\-]{8,80}:[A-Za-z0-9_\\-]{8,200}");

    private final JdbcClient jdbc;
    private final SecretBox box;
    private final VideoModel video;
    private final VideoProperties properties;
    private final Clock clock;
    /** O saldo pré-pago (null nos testes de unidade = desligado). */
    private com.booksmith.billing.api.Wallet wallet;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWallet(com.booksmith.billing.api.Wallet wallet) {
        this.wallet = wallet;
    }

    VideoKeys(JdbcClient jdbc, SecretBox box, VideoModel video, VideoProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.box = box;
        this.video = video;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * @param source  {@code own} (a chave do autor), {@code house} (o crédito do Booksmith), {@code wallet} (o saldo
     *                pré-pago da conta paga cada vídeo) ou {@code missing}
     * @param hint    os 4 últimos caracteres da chave do autor (null sem chave)
     * @param balance o saldo da conta usada, em US$, quando a chave deixa ler (null = não dá para saber)
     */
    public record Status(String source, String hint, Double balance) {
    }

    public Status status(UUID ownerId) {
        Optional<Stored> stored = stored(ownerId);
        if (stored.isPresent()) {
            return new Status("own", stored.get().hint(), video.balance(open(stored.get())));
        }
        if (house(ownerId)) {
            return new Status("house", null, null);
        }
        return walletOn() ? new Status("wallet", null, null) : new Status("missing", null, null);
    }

    /**
     * A chave para pedir o vídeo desta conta: a do autor, ou null para usar a do Booksmith.
     *
     * @throws ApiException 402 {@code video_key_required} sem chave e fora das contas da casa
     */
    public Optional<String> keyFor(UUID ownerId) {
        Optional<Stored> stored = stored(ownerId);
        if (stored.isPresent()) {
            return Optional.of(open(stored.get()));
        }
        if (house(ownerId) || walletOn()) {
            return Optional.empty();
        }
        throw new ApiException(org.springframework.http.HttpStatus.PAYMENT_REQUIRED, "video_key_required",
                "Para gerar vídeo, cadastre a sua chave da fal.ai na página da novela.");
    }

    /** A chave guardada do autor, para acompanhar um vídeo pedido com ela. */
    Optional<String> ownKey(UUID ownerId) {
        return stored(ownerId).map(this::open);
    }

    /** Confere na fal.ai (sem gastar) e guarda criptografada. */
    public Status save(UUID ownerId, String key) {
        String clean = key == null ? "" : key.strip();
        if (!FORMAT.matcher(clean).matches()) {
            throw ApiException.unprocessable("video_key_invalid",
                    "Isso não parece uma chave da fal.ai. Copie a chave inteira (tem dois-pontos no meio).").withMessageKey("video_key_invalid.2");
        }
        if (video.verifyKey(clean) == VideoModel.KeyCheck.INVALID) {
            throw ApiException.unprocessable("video_key_invalid",
                    "A fal.ai não aceitou essa chave. Confira se copiou inteira ou crie outra.").withMessageKey("video_key_invalid.1");
        }
        Timestamp now = Timestamp.from(Instant.now(clock));
        jdbc.sql("""
                        insert into novela.video_keys (owner_id, sealed, hint, created_at, updated_at)
                        values (:owner, :sealed, :hint, :now, :now)
                        on conflict (owner_id) do update set sealed = excluded.sealed, hint = excluded.hint,
                                                             updated_at = excluded.updated_at
                        """)
                .param("owner", ownerId).param("sealed", box.seal(clean))
                .param("hint", clean.substring(clean.length() - 4)).param("now", now).update();
        log.info("Chave da fal.ai do autor {} cadastrada", ownerId);
        return status(ownerId);
    }

    public Status remove(UUID ownerId) {
        jdbc.sql("delete from novela.video_keys where owner_id = :owner").param("owner", ownerId).update();
        return status(ownerId);
    }

    /**
     * Da casa: as contas da lista, ou todas com o gerador de teste (que não custa nada). Com o saldo ligado, o gerador
     * de teste também cobra do saldo (é assim que os testes conferem a cobrança).
     */
    boolean house(UUID ownerId) {
        return properties.houseUsers().contains(ownerId) || ("fake".equals(video.provider()) && !walletOn());
    }

    /** O vídeo desta conta sai do saldo pré-pago: sem chave própria, fora da casa e com o saldo ligado. */
    boolean paysWithWallet(UUID ownerId) {
        return walletOn() && !house(ownerId) && stored(ownerId).isEmpty();
    }

    private boolean walletOn() {
        return wallet != null && wallet.enabled();
    }

    private record Stored(String sealed, String hint) {
    }

    private Optional<Stored> stored(UUID ownerId) {
        return jdbc.sql("select sealed, hint from novela.video_keys where owner_id = :owner").param("owner", ownerId)
                .query((rs, i) -> new Stored(rs.getString(1), rs.getString(2))).optional();
    }

    private String open(Stored stored) {
        return box.open(stored.sealed());
    }
}
