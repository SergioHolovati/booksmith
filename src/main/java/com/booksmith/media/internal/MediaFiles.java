package com.booksmith.media.internal;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.util.regex.Pattern;

/** Lê um arquivo do bucket para a rota {@code /media}, com o pedaço pedido ({@code Range}, para o vídeo avançar). */
@Component
@RequiredArgsConstructor
public class MediaFiles {

    /** Um intervalo só; o S3 não aceita vários, e aí o arquivo vai inteiro. */
    private static final Pattern SINGLE_RANGE = Pattern.compile("^bytes=\\d*-\\d*$");

    private final S3Client s3Client;
    private final MediaProperties properties;

    /**
     * @throws software.amazon.awssdk.services.s3.model.NoSuchKeyException se o arquivo não existe
     * @throws software.amazon.awssdk.services.s3.model.S3Exception        416 se o intervalo não cabe no arquivo
     */
    public ResponseInputStream<GetObjectResponse> open(String key, String range) {
        GetObjectRequest.Builder request = GetObjectRequest.builder().bucket(properties.bucket()).key(key);
        if (range != null && SINGLE_RANGE.matcher(range).matches() && !"bytes=-".equals(range)) {
            request.range(range);
        }
        return s3Client.getObject(request.build());
    }
}
