package com.booksmith.media.internal;

import com.booksmith.common.time.RunAlone;
import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.ImageReviews;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A fila de revisão da moderação ({@code media.image_reviews}). O registro é gravado numa transação própria: a
 * recusa da imagem (que desfaz a transação de quem enviou) não apaga o registro de que ela foi tentada. A recusada
 * fica na quarentena ({@code <dono>/quarantine/…}, só a equipe abre) por {@link #QUARANTINE_DAYS} dias.
 */
@Slf4j
@Component
class ImageReviewStore implements ImageReviews {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate own;
    private final S3Client s3Client;
    private final MediaProperties properties;
    private final Clock clock;
    private final org.springframework.context.ApplicationEventPublisher events;

    /** Quanto tempo a recusada fica guardada para a equipe conferir. */
    static final Duration QUARANTINE_DAYS = Duration.ofDays(30);

    ImageReviewStore(JdbcClient jdbc, PlatformTransactionManager transactions, S3Client s3Client,
                     MediaProperties properties, Clock clock,
                     org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.own = new TransactionTemplate(transactions);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.s3Client = s3Client;
        this.properties = properties;
        this.clock = clock;
        this.events = events;
    }

    /** A impressão digital do arquivo (para liberar o mesmo arquivo depois). */
    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** O moderador já liberou este arquivo para esta pessoa: entra sem passar pelo classificador. */
    boolean allowed(UUID ownerId, byte[] bytes) {
        return Boolean.TRUE.equals(jdbc.sql("""
                        select exists(select 1 from media.moderation_allowed where owner_id = :owner and content_hash = :hash)
                        """)
                .param("owner", ownerId).param("hash", hash(bytes)).query(Boolean.class).single());
    }

    /** Imagem guardada que o admin precisa olhar. */
    void pending(UUID ownerId, ImageCategory category, String key, String url, double score, String reason) {
        insert(ownerId, category, key, url, score, "pending", reason, null, null);
    }

    /**
     * Recusada na hora: o arquivo vai para a quarentena (só a equipe abre) para o moderador conferir e, se for engano,
     * liberar. Ilegível não guarda (não há o que ver).
     *
     * @param subjectId a que pertence, quando se sabe (a cena da novela); null nas imagens
     */
    void blocked(UUID ownerId, ImageCategory category, double score, String reason, byte[] bytes, String extension,
                 String contentType, UUID subjectId) {
        String key = null;
        String url = null;
        if (bytes != null && !"ilegível".equals(reason)) {
            try {
                key = MediaKeys.of(ownerId, MediaKeys.QUARANTINE, extension);
                s3Client.putObject(PutObjectRequest.builder().bucket(properties.bucket()).key(key)
                        .contentType(contentType).build(), RequestBody.fromBytes(bytes));
                url = properties.publicBaseUrl() + "/" + key;
            } catch (RuntimeException e) {
                // Sem a quarentena, a recusa continua valendo; só não dá para conferir depois
                log.warn("Moderação: não deu para guardar a recusada na quarentena: {}", e.getMessage());
                key = null;
            }
        }
        insert(ownerId, category, key, url, score, "blocked", reason, bytes == null ? null : hash(bytes), subjectId);
    }

    /** Recusada sem o arquivo (as chamadas antigas). */
    void blocked(UUID ownerId, ImageCategory category, double score, String reason) {
        insert(ownerId, category, null, null, score, "blocked", reason, null, null);
    }

    private void insert(UUID ownerId, ImageCategory category, String key, String url, double score, String status,
                        String reason, String contentHash, UUID subjectId) {
        own.executeWithoutResult(tx -> jdbc.sql("""
                        insert into media.image_reviews
                            (id, owner_id, category, image_key, image_url, score, status, reason, content_hash,
                             subject_id, created_at)
                        values (:id, :owner, :category, :key, :url, :score, :status, :reason, :hash, :subject, :at)
                        """)
                .param("id", UUID.randomUUID())
                .param("owner", ownerId)
                .param("category", category.name())
                .param("key", key)
                .param("url", url)
                .param("score", score)
                .param("status", status)
                .param("reason", reason)
                .param("hash", contentHash)
                .param("subject", subjectId)
                .param("at", Timestamp.from(Instant.now(clock)))
                .update());
    }

    @Override
    public java.util.Set<String> pendingAmong(java.util.Collection<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return java.util.Set.of();
        }
        return new java.util.HashSet<>(jdbc.sql("""
                        select image_url from media.image_reviews where status = 'pending' and image_url = any(:urls)
                        """)
                .param("urls", urls.toArray(new String[0])).query(String.class).list());
    }

    @Override
    public List<Review> list(int limit) {
        return jdbc.sql("""
                        select id, owner_id, category, image_url, score, status, reason, created_at, decided_at
                        from media.image_reviews
                        order by (status = 'pending') desc, created_at desc
                        limit :limit
                        """)
                .param("limit", Math.clamp(limit, 1, 500))
                .query((rs, row) -> new Review(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                        rs.getString("category"), rs.getString("image_url"), rs.getDouble("score"),
                        rs.getString("status"), rs.getString("reason"), rs.getTimestamp("created_at").toInstant(),
                        Optional.ofNullable(rs.getTimestamp("decided_at")).map(Timestamp::toInstant).orElse(null)))
                .list();
    }

    @Override
    public boolean keep(UUID id, UUID adminId) {
        return decide(id, adminId, "kept", List.of("pending"));
    }

    @Override
    public boolean remove(UUID id, UUID adminId) {
        Optional<String> key = jdbc.sql("""
                        select image_key from media.image_reviews
                         where id = :id and image_key is not null and status in ('pending', 'blocked')
                        """)
                .param("id", id)
                .query(String.class)
                .optional();
        if (key.isEmpty()) {
            return false;
        }
        delete(key.get());
        log.warn("Moderação: imagem {} removida pelo admin {}", key.get(), adminId);
        boolean decided = decide(id, adminId, "removed", List.of("pending", "blocked"));
        if (decided) {
            // A equipe confirmou que a imagem viola as regras: vira sugestão de strike (conduta)
            jdbc.sql("select owner_id, category from media.image_reviews where id = :id").param("id", id)
                    .query((rs, row) -> new com.booksmith.common.conduct.ConductSignal(rs.getObject(1, UUID.class),
                            com.booksmith.common.conduct.ConductSignal.Kind.MODERATION,
                            "Imagem recusada pela moderação" + category(rs.getString(2)), "image:" + id))
                    .optional().filter(s -> s.userId() != null).ifPresent(events::publishEvent);
        }
        return decided;
    }

    private static String category(String category) {
        return category == null || category.isBlank() ? "" : " (" + category + ")";
    }

    /** Uma recusada guardada na quarentena. */
    private record Quarantined(UUID ownerId, String category, String key, String hash, UUID subjectId) {
    }

    @Override
    public boolean release(UUID id, UUID adminId) {
        Optional<Quarantined> found = jdbc.sql("""
                        select owner_id, category, image_key, content_hash, subject_id from media.image_reviews
                         where id = :id and status = 'blocked' and image_key is not null and content_hash is not null
                        """)
                .param("id", id)
                .query((rs, i) -> new Quarantined(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getObject(5, UUID.class)))
                .optional();
        if (found.isEmpty()) {
            return false;
        }
        Quarantined item = found.get();
        jdbc.sql("""
                        insert into media.moderation_allowed (owner_id, content_hash, review_id, created_at)
                        values (:owner, :hash, :review, :at) on conflict do nothing
                        """)
                .param("owner", item.ownerId()).param("hash", item.hash()).param("review", id)
                .param("at", Timestamp.from(Instant.now(clock))).update();
        String url = null;
        // O vídeo da novela não é reenviado pela pessoa (o gerador faz outro): sai da quarentena para os vídeos
        if (ImageCategory.NOVELA_VIDEO.name().equals(item.category()) && item.subjectId() != null) {
            String target = MediaKeys.of(item.ownerId(), MediaKeys.VIDEOS, "mp4");
            s3Client.copyObject(CopyObjectRequest.builder().sourceBucket(properties.bucket()).sourceKey(item.key())
                    .destinationBucket(properties.bucket()).destinationKey(target).build());
            url = properties.publicBaseUrl() + "/" + target;
        }
        if (!decide(id, adminId, "released", List.of("blocked"))) {
            return false;
        }
        delete(item.key());
        jdbc.sql("update media.image_reviews set image_key = null, image_url = :url where id = :id")
                .param("url", url).param("id", id).update();
        log.warn("Moderação: recusada {} liberada pelo admin {}", id, adminId);
        if (url != null) {
            events.publishEvent(new Released(item.ownerId(), item.category(), item.subjectId(), url));
        }
        return true;
    }

    /** Apaga da quarentena o que passou de {@link #QUARANTINE_DAYS} dias (a recusa e o registro ficam). */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 17 4 * * *", zone = "America/Sao_Paulo")
    void purgeQuarantine() {
        RunAlone.run(runAlone, "quarentena", Duration.ofMinutes(30), this::purgeQuarantineHere);
    }

    private void purgeQuarantineHere() {
        List<UUID> old = jdbc.sql("""
                        select id from media.image_reviews
                         where status = 'blocked' and image_key is not null and created_at < :limit
                         limit 500
                        """)
                .param("limit", Timestamp.from(Instant.now(clock).minus(QUARANTINE_DAYS)))
                .query(UUID.class).list();
        for (UUID id : old) {
            jdbc.sql("select image_key from media.image_reviews where id = :id").param("id", id)
                    .query(String.class).optional().ifPresent(this::delete);
            jdbc.sql("update media.image_reviews set image_key = null, image_url = null where id = :id")
                    .param("id", id).update();
        }
        if (!old.isEmpty()) {
            log.info("Moderação: {} recusadas apagadas da quarentena (mais de {} dias)", old.size(),
                    QUARANTINE_DAYS.toDays());
        }
    }

    private void delete(String key) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket()).key(key).build());
        } catch (RuntimeException e) {
            log.warn("Moderação: não deu para apagar {}: {}", key, e.getMessage());
        }
    }

    private boolean decide(UUID id, UUID adminId, String status, List<String> from) {
        return jdbc.sql("""
                        update media.image_reviews set status = :status, decided_at = :at, decided_by = :admin
                        where id = :id and status in (:from)
                        """)
                .param("status", status)
                .param("from", from)
                .param("at", Timestamp.from(Instant.now(clock)))
                .param("admin", adminId)
                .param("id", id)
                .update() == 1;
    }
}
