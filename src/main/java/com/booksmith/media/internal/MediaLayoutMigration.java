package com.booksmith.media.internal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.util.List;

/**
 * Uma pasta por pessoa (01/12/2026): move o que ainda está no formato antigo ({@code <tipo>/<dono>/<arquivo>}) para
 * {@code <dono>/<tipo>/<arquivo>}. As URLs no banco a migração V62 já trocou. Roda a cada início e não faz nada quando
 * não sobra arquivo antigo; uma falha fica no log e não impede a API de subir.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class MediaLayoutMigration {

    private static final List<String> OLD_PREFIXES = List.of(MediaKeys.AVATARS, MediaKeys.COVERS, MediaKeys.MAPS,
            MediaKeys.GALLERY, MediaKeys.VIDEOS, MediaKeys.DOCUMENTS);

    private final S3Client s3Client;
    private final MediaProperties properties;

    @EventListener(ApplicationReadyEvent.class)
    void moveLegacyKeys() {
        int moved = 0;
        try {
            for (String prefix : OLD_PREFIXES) {
                for (S3Object object : s3Client.listObjectsV2Paginator(ListObjectsV2Request.builder()
                        .bucket(properties.bucket()).prefix(prefix + "/").build()).contents()) {
                    String target = MediaKeys.fromLegacy(object.key()).orElse(null);
                    if (target == null) {
                        log.warn("Arquivo fora do padrão no bucket, ficou onde está: {}", object.key());
                        continue;
                    }
                    s3Client.copyObject(CopyObjectRequest.builder()
                            .sourceBucket(properties.bucket()).sourceKey(object.key())
                            .destinationBucket(properties.bucket()).destinationKey(target).build());
                    s3Client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket()).key(object.key()).build());
                    moved++;
                }
            }
        } catch (RuntimeException e) {
            log.error("Não deu para mover os arquivos para as pastas por pessoa ({} movidos até aqui)", moved, e);
            return;
        }
        if (moved > 0) {
            log.info("Arquivos movidos para as pastas por pessoa: {}", moved);
        }
    }
}
