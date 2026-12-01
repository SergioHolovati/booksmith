package com.booksmith.identity.internal.staff;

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
 * O cookie de mídia do backoffice: a moderação e o suporte abrem qualquer arquivo de {@code /media}. Mesmas regras do
 * cookie dos clientes ({@code HttpOnly}, {@code SameSite=Strict}, só em {@code /media}), na sessão da equipe.
 */
@Component
public class StaffMediaCookie implements MediaViewers {

    public static final String NAME = "booksmith_staff_media";
    private static final String PATH = "/media";

    private final StaffTokens tokens;
    private final StaffProperties properties;

    StaffMediaCookie(StaffTokens tokens, StaffProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    public void write(HttpServletResponse response, String accessToken) {
        tokens.mediaToken(accessToken).ifPresent(token ->
                response.addHeader(HttpHeaders.SET_COOKIE, cookie(token, StaffTokens.SESSION_TTL)));
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO));
    }

    @Override
    public Optional<Viewer> viewer(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                return tokens.mediaViewer(cookie.getValue()).map(id -> new Viewer(id, true));
            }
        }
        return Optional.empty();
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.adminUrl() != null && properties.adminUrl().startsWith("https://"))
                .sameSite("Strict")
                .path(PATH)
                .maxAge(maxAge)
                .build()
                .toString();
    }
}
