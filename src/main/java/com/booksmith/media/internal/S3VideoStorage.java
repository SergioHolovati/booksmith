package com.booksmith.media.internal;

import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.VideoStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** MP4 em {@code <dono>/videos/<id>.mp4}, no bucket das imagens. */
@Slf4j
@Service
@RequiredArgsConstructor
class S3VideoStorage implements VideoStorage {

    /** Uma cena de 5 a 10 segundos fica em poucos MB; um filme de 12 cenas, em algumas dezenas. */
    static final int MAX_BYTES = 60 * 1024 * 1024;
    static final int MAX_FILM_BYTES = 200 * 1024 * 1024;

    private static final byte[] FTYP = "ftyp".getBytes(StandardCharsets.US_ASCII);

    private final S3Client s3Client;
    private final MediaProperties properties;
    private final ImageModeration moderation;
    private final VideoTools tools;
    private final ImageReviewStore reviews;
    private final ApplicationEventPublisher events;

    /** MP4 começa com o tamanho da caixa (4 bytes) e "ftyp". */
    static boolean isMp4(byte[] bytes) {
        return bytes != null && bytes.length > 8 && Arrays.equals(Arrays.copyOfRange(bytes, 4, 8), FTYP);
    }

    @Override
    public String store(UUID ownerId, byte[] mp4) {
        return store(ownerId, mp4, null);
    }

    @Override
    public String store(UUID ownerId, byte[] mp4, UUID subjectId) {
        return store(ownerId, mp4, subjectId, false);
    }

    @Override
    public String store(UUID ownerId, byte[] mp4, UUID subjectId, boolean adults) {
        if (!isMp4(mp4)) {
            throw ApiException.unprocessable("video_invalid", "O arquivo não é um vídeo MP4.");
        }
        if (mp4.length > MAX_BYTES) {
            throw ApiException.unprocessable("video_too_large", "O vídeo passa de 60 MB.");
        }
        ImageModeration.Verdict verdict = check(mp4, adults);
        if (verdict.decision() == ImageModeration.Decision.BLOCK) {
            reviews.blocked(ownerId, ImageCategory.NOVELA_VIDEO, verdict.score(), verdict.reason(), mp4, "mp4",
                    "video/mp4", subjectId);
            events.publishEvent(new SecurityIncident(SecurityIncident.Kind.IMAGE_BLOCKED, ImageCategory.NOVELA_VIDEO.name()));
            log.warn("Moderação: vídeo recusado ({}, {}) de userId: {}", verdict.reason(), verdict.score(), ownerId);
            throw ApiException.unprocessable("video_blocked", "ilegível".equals(verdict.reason())
                    ? "O vídeo veio num formato que não dá para ler. Tente de novo."
                    : "A moderação recusou este vídeo: em algum momento ele parece ter nudez ou sexo. "
                            + "Mude a descrição ou o quadro da cena; se for engano, fale com o suporte.");
        }
        String key = put(ownerId, mp4);
        String url = properties.publicBaseUrl() + "/" + key;
        if (verdict.decision() == ImageModeration.Decision.REVIEW) {
            reviews.pending(ownerId, ImageCategory.NOVELA_VIDEO, key, url, verdict.score(), verdict.reason());
            events.publishEvent(new SecurityIncident(SecurityIncident.Kind.IMAGE_FLAGGED, ImageCategory.NOVELA_VIDEO.name()));
            log.warn("Moderação: vídeo {} para revisão ({}, {}) de userId: {}", key, verdict.reason(), verdict.score(),
                    ownerId);
        }
        return url;
    }

    /** Sem a moderação ligada (desenvolvimento), não confere; ligada, confere quadro a quadro. */
    private ImageModeration.Verdict check(byte[] mp4, boolean adults) {
        if (!moderation.enabled()) {
            return new ImageModeration.Verdict(ImageModeration.Decision.UNCHECKED, 0);
        }
        List<byte[]> frames;
        try {
            frames = tools.frames(mp4);
        } catch (ApiException e) {
            if ("video_unreadable".equals(e.getCode())) {
                return new ImageModeration.Verdict(ImageModeration.Decision.BLOCK, 1, "ilegível");
            }
            throw e;
        }
        if (frames.isEmpty()) {
            return new ImageModeration.Verdict(ImageModeration.Decision.BLOCK, 1, "ilegível");
        }
        List<ImageModeration.Verdict> verdicts = new ArrayList<>();
        for (byte[] frame : frames) {
            verdicts.add(moderation.check(frame));
        }
        return worst(verdicts, adults);
    }

    /**
     * O pior quadro decide, no rigor de quando pode haver menor na cena.
     */
    static ImageModeration.Verdict worst(List<ImageModeration.Verdict> verdicts) {
        return worst(verdicts, false);
    }

    /**
     * O pior quadro decide. Nudez clara recusa sempre. Nudez em dúvida (o classificador conta decote e roupa de banho)
     * recusa quando pode haver menor na cena; só com adultos ({@code adults}), entra e vai para a revisão da equipe.
     * Violência e ódio vão para a revisão (são temas de livro).
     */
    static ImageModeration.Verdict worst(List<ImageModeration.Verdict> verdicts, boolean adults) {
        ImageModeration.Verdict review = null;
        for (ImageModeration.Verdict v : verdicts) {
            if (v.decision() == ImageModeration.Decision.BLOCK) {
                return v;
            }
            if (v.decision() == ImageModeration.Decision.REVIEW) {
                if ("nudez".equals(v.reason()) && !adults) {
                    return new ImageModeration.Verdict(ImageModeration.Decision.BLOCK, v.score(), "nudez");
                }
                if (review == null || v.score() > review.score()) {
                    review = v;
                }
            }
        }
        if (review != null) {
            return review;
        }
        double top = verdicts.stream().mapToDouble(ImageModeration.Verdict::score).max().orElse(0);
        return new ImageModeration.Verdict(verdicts.isEmpty() ? ImageModeration.Decision.UNCHECKED
                : verdicts.getFirst().decision(), top);
    }

    @Override
    public String film(UUID ownerId, List<FilmScene> scenes) {
        List<VideoTools.Clip> clips = new ArrayList<>();
        for (FilmScene scene : scenes) {
            byte[] bytes = read(scene.videoUrl()).orElseThrow(() -> ApiException.unprocessable("film_scene_missing",
                    "Uma das cenas escolhidas não está mais guardada. Gere o vídeo dela de novo ou tire do filme."));
            clips.add(new VideoTools.Clip(bytes, scene.caption()));
        }
        byte[] film = tools.film(clips);
        if (!isMp4(film) || film.length > MAX_FILM_BYTES) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "film_failed",
                    "Não deu para montar o filme agora. Tente de novo; se continuar, fale com o suporte.");
        }
        return properties.publicBaseUrl() + "/" + put(ownerId, film);
    }

    private String put(UUID ownerId, byte[] mp4) {
        String key = MediaKeys.of(ownerId, MediaKeys.VIDEOS, "mp4");
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(properties.bucket())
                        .key(key)
                        .contentType("video/mp4")
                        .build(),
                RequestBody.fromBytes(mp4));
        return key;
    }

    @Override
    public java.util.Optional<byte[]> read(String url) {
        String key = key(url);
        if (key == null) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(s3Client.getObjectAsBytes(GetObjectRequest.builder().bucket(properties.bucket())
                    .key(key).build()).asByteArray());
        } catch (RuntimeException e) {
            log.warn("Não deu para ler o vídeo {}: {}", url, e.getMessage());
            return java.util.Optional.empty();
        }
    }

    @Override
    public void delete(String url) {
        String key = key(url);
        if (key == null) {
            return;
        }
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket()).key(key).build());
        } catch (RuntimeException e) {
            log.error("Erro ao remover o vídeo {}", url, e);
        }
    }

    /** Só vídeos deste armazenamento (pasta videos/ de alguém). */
    private String key(String url) {
        String prefix = properties.publicBaseUrl() + "/";
        if (url == null || !url.startsWith(prefix)) {
            return null;
        }
        String key = url.substring(prefix.length());
        return MediaKeys.isType(key, MediaKeys.VIDEOS) ? key : null;
    }
}
