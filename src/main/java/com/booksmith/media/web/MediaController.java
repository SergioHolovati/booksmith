package com.booksmith.media.web;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.MediaViewers;
import com.booksmith.media.api.PublicMedia;
import com.booksmith.media.internal.MediaFiles;
import com.booksmith.media.internal.MediaKeys;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Os arquivos do bucket ({@code /media/<dono>/<tipo>/<arquivo>}; o Caddy e o proxy de desenvolvimento trazem para
 * cá). O bucket não é aberto para fora: cada arquivo passa por aqui e só abre para o dono (pelo cookie de mídia),
 * para a equipe (no backoffice) ou para todos quando está numa obra publicada na Estante. A quarentena da
 * moderação ({@code <dono>/quarantine/…}) só para a equipe. Qualquer outro caso é
 * 404, sem dizer se o arquivo existe.
 */
@Slf4j
@RestController
@RequestMapping(MediaController.PREFIX)
@RequiredArgsConstructor
class MediaController {

    static final String PREFIX = "/api/v1/media";
    private static final Set<String> SAFE_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "video/mp4",
            "application/pdf");

    private final List<MediaViewers> viewers;
    private final List<PublicMedia> publicMedia;
    private final MediaFiles files;

    @GetMapping("/**")
    void file(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String key = request.getRequestURI().substring(request.getContextPath().length() + PREFIX.length() + 1);
        MediaKeys.Parsed parsed = MediaKeys.parse(key).orElseThrow(MediaController::notFound);
        if (!allowed(parsed, key, request)) {
            throw notFound();
        }
        try (ResponseInputStream<GetObjectResponse> in = files.open(key, request.getHeader(HttpHeaders.RANGE))) {
            GetObjectResponse object = in.response();
            String type = object.contentType() != null && SAFE_TYPES.contains(object.contentType())
                    ? object.contentType() : "application/octet-stream";
            response.setStatus(object.contentRange() != null ? HttpStatus.PARTIAL_CONTENT.value() : HttpStatus.OK.value());
            response.setContentType(type);
            if (object.contentLength() != null) {
                response.setContentLengthLong(object.contentLength());
            }
            if (object.contentRange() != null) {
                response.setHeader(HttpHeaders.CONTENT_RANGE, object.contentRange());
            }
            response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
            // "private": a Cloudflare e qualquer cache no caminho não guardam; só o navegador de quem pode ver
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, max-age=86400");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline");
            if (object.eTag() != null) {
                response.setHeader(HttpHeaders.ETAG, object.eTag());
            }
            try {
                in.transferTo(response.getOutputStream());
            } catch (IOException e) {
                // Quem pediu desistiu no meio (rolou a tela, avançou o vídeo): nada a fazer
                log.debug("Envio de {} interrompido: {}", key, e.getMessage());
            }
        } catch (NoSuchKeyException e) {
            throw notFound().causedBy(e);
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value()) {
                throw new ApiException(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "media_range_invalid",
                        "Intervalo fora do arquivo.").causedBy(e);
            }
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw notFound().causedBy(e);
            }
            throw e;
        }
    }

    private boolean allowed(MediaKeys.Parsed parsed, String key, HttpServletRequest request) {
        // A quarentena da moderação só abre para a equipe: nem o dono vê o que foi recusado, e nunca é pública
        boolean quarantine = MediaKeys.QUARANTINE.equals(parsed.type());
        for (MediaViewers source : viewers) {
            Optional<MediaViewers.Viewer> viewer = source.viewer(request);
            if (viewer.isPresent() && (viewer.get().staff()
                    || (!quarantine && viewer.get().userId().equals(parsed.ownerId())))) {
                return true;
            }
        }
        return !quarantine && publicMedia.stream().anyMatch(p -> p.isPublic(key));
    }

    private static ApiException notFound() {
        return ApiException.notFound("media_not_found", "Arquivo não encontrado.");
    }
}
