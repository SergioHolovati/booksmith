package com.booksmith.media.internal;

import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.quota.StorageAllowance;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Duration;
import java.util.UUID;

/**
 * Quanto cada conta já guarda no bucket (imagens e PDFs da pasta dela; vídeos da novela e quarentena ficam de fora) e
 * a conferência antes de gravar: passou do plano, 422 {@code storage_full} e a equipe recebe um alerta. O total fica
 * 10 minutos no Redis (somar o bucket a cada envio sairia caro); cada gravação soma ao total guardado e apagar zera.
 */
@Slf4j
@Component
class StorageUsage {

    static final Duration CACHE = Duration.ofMinutes(10);
    private static final String KEY = "media:storage-used:";

    private final S3Client s3Client;
    private final MediaProperties properties;
    private final StringRedisTemplate redis;
    private final ObjectProvider<StorageAllowance> allowance;
    private final ApplicationEventPublisher events;

    StorageUsage(S3Client s3Client, MediaProperties properties, StringRedisTemplate redis,
                 ObjectProvider<StorageAllowance> allowance, ApplicationEventPublisher events) {
        this.s3Client = s3Client;
        this.properties = properties;
        this.redis = redis;
        this.allowance = allowance;
        this.events = events;
    }

    /** Recusa se {@code incoming} bytes a mais passam do espaço do plano da conta. */
    void require(UUID ownerId, long incoming, String type) {
        StorageAllowance plans = allowance.getIfAvailable();
        if (plans == null) {
            return;
        }
        long limit = plans.storageBytes(ownerId);
        if (limit <= 0 || used(ownerId) + incoming <= limit) {
            return;
        }
        events.publishEvent(new SecurityIncident(SecurityIncident.Kind.STORAGE_FULL, type));
        log.warn("Armazenamento: limite de {} MB atingido por userId: {}", limit / (1024 * 1024), ownerId);
        throw ApiException.unprocessable("storage_full",
                "Você chegou ao limite de armazenamento da conta. Apague imagens que não usa ou fale com o suporte.");
    }

    /** Uma gravação de {@code bytes}: soma ao total guardado (se não há total guardado, a próxima conta soma tudo). */
    void added(UUID ownerId, long bytes) {
        try {
            String key = KEY + ownerId;
            if (Boolean.TRUE.equals(redis.hasKey(key))) {
                redis.opsForValue().increment(key, bytes);
            }
        } catch (RuntimeException e) {
            log.warn("Armazenamento: não foi possível somar o envio de userId: {}", ownerId, e);
        }
    }

    /** Algo da conta foi apagado: o total é refeito na próxima conferência. */
    void removed(UUID ownerId) {
        try {
            redis.delete(KEY + ownerId);
        } catch (RuntimeException e) {
            log.warn("Armazenamento: não foi possível zerar o total de userId: {}", ownerId, e);
        }
    }

    /** Bytes guardados pela conta (sem vídeos e sem quarentena). */
    long used(UUID ownerId) {
        String key = KEY + ownerId;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return Long.parseLong(cached);
            }
        } catch (RuntimeException e) {
            log.warn("Armazenamento: Redis indisponível, somando o bucket de userId: {}", ownerId, e);
        }
        long total = s3Client.listObjectsV2Paginator(ListObjectsV2Request.builder()
                        .bucket(properties.bucket()).prefix(ownerId + "/").build())
                .contents().stream()
                .filter(o -> counts(o.key()))
                .mapToLong(S3Object::size)
                .sum();
        try {
            redis.opsForValue().set(key, Long.toString(total), CACHE);
        } catch (RuntimeException e) {
            log.debug("Armazenamento: total não guardado no Redis", e);
        }
        return total;
    }

    private static boolean counts(String key) {
        return MediaKeys.parse(key)
                .map(p -> !MediaKeys.VIDEOS.equals(p.type()) && !MediaKeys.QUARANTINE.equals(p.type()))
                .orElse(false);
    }
}
