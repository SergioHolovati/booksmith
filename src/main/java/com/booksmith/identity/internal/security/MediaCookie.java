package com.booksmith.identity.internal.security;

import com.booksmith.media.api.MediaViewers;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * O cookie que abre as imagens, PDFs e vídeos da própria pessoa em {@code /media}: o navegador não manda o token de
 * acesso numa {@code <img>}, só cookies. {@code HttpOnly}, {@code SameSite=Strict} e só no caminho {@code /media};
 * vale para a mesma sessão do login (acabou a sessão, acabou o cookie) e não serve como token de acesso da API.
 */
@Component
public class MediaCookie implements MediaViewers {

    public static final String NAME = "booksmith_media";
    static final String PATH = "/media";

    private final JwtTokenProvider tokens;
    private final SecurityProperties properties;

    MediaCookie(JwtTokenProvider tokens, SecurityProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    /** Grava o cookie para a sessão do token de acesso (no login e a cada renovação). */
    public void write(HttpServletResponse response, String accessToken) {
        tokens.mediaToken(accessToken).ifPresent(token ->
                response.addHeader(HttpHeaders.SET_COOKIE, cookie(token, JwtTokenProvider.MEDIA_TTL)));
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO));
    }

    @Override
    public Optional<Viewer> viewer(HttpServletRequest request) {
        return value(request, NAME).flatMap(tokens::mediaViewer).map(id -> new Viewer(id, false));
    }

    static Optional<String> value(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.frontendUrl() != null && properties.frontendUrl().startsWith("https://"))
                .sameSite("Strict")
                .path(PATH)
                .maxAge(maxAge)
                .build()
                .toString();
    }
}
