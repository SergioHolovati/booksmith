package com.booksmith.media.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.VideoStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** MP4 em {@code videos/<dono>/<id>.mp4}, no bucket das imagens. */
@Slf4j
@Service
@RequiredArgsConstructor
class S3VideoStorage implements VideoStorage {

    /** Uma cena de 5 a 10 segundos fica em poucos MB. */
    static final int MAX_BYTES = 60 * 1024 * 1024;

    private static final byte[] FTYP = "ftyp".getBytes(StandardCharsets.US_ASCII);

    private final S3Client s3Client;
    private final MediaProperties properties;

    /** MP4 começa com o tamanho da caixa (4 bytes) e "ftyp". */
    static boolean isMp4(byte[] bytes) {
        return bytes != null && bytes.length > 8 && Arrays.equals(Arrays.copyOfRange(bytes, 4, 8), FTYP);
    }

    @Override
    public String store(UUID ownerId, byte[] mp4) {
        if (!isMp4(mp4)) {
            throw ApiException.unprocessable("video_invalid", "O arquivo não é um vídeo MP4.");
        }
        if (mp4.length > MAX_BYTES) {
            throw ApiException.unprocessable("video_too_large", "O vídeo passa de 60 MB.");
        }
        String key = "videos/%s/%s.mp4".formatted(ownerId, UUID.randomUUID());
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(properties.bucket())
                        .key(key)
                        .contentType("video/mp4")
                        .build(),
                RequestBody.fromBytes(mp4));
        return properties.publicBaseUrl() + "/" + key;
    }

    @Override
    public void delete(String url) {
        String prefix = properties.publicBaseUrl() + "/videos/";
        if (url == null || !url.startsWith(prefix)) {
            return;
        }
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket())
                    .key(url.substring(properties.publicBaseUrl().length() + 1)).build());
        } catch (RuntimeException e) {
            log.error("Erro ao remover o vídeo {}", url, e);
        }
    }
}
