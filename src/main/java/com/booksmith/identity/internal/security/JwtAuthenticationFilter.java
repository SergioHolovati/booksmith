package com.booksmith.identity.internal.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** Não é um @Component de propósito: é registrado só dentro da cadeia do Spring Security. */
class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";
    private static final String AUTH_PREFIX = "/api/v1/auth/";
    private static final String MFA_PATH = "/api/v1/me/mfa";

    private final JwtTokenProvider tokenProvider;

    JwtAuthenticationFilter(JwtTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER)) {
            var verified = tokenProvider.verify(header.substring(BEARER.length()));
            if (verified.isPresent() && verified.get().profilePending() && !allowedWhilePending(request)) {
                // Conta nova do Google: até informar a data de nascimento (idade mínima), só completa o cadastro
                forbid(response, PROFILE_INCOMPLETE);
                return;
            }
            if (verified.isPresent() && verified.get().documentPending() && !allowedWhileDocumentPending(request)) {
                // Sem CPF (verificação de idade): até informar, só a tela do CPF
                forbid(response, DOCUMENT_REQUIRED);
                return;
            }
            if (verified.isPresent() && verified.get().termsPending() && !allowedWhileTermsPending(request)) {
                // Versão nova dos termos: até aceitar, só a tela de aceite
                forbid(response, TERMS_OUTDATED);
                return;
            }
            if (verified.isPresent() && verified.get().mfaPending() && !allowedWhileMfaPending(request)) {
                // MFA obrigatório: até ativar um método, só configura o MFA
                forbid(response, MFA_SETUP_REQUIRED);
                return;
            }
            verified.ifPresent(v -> {
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(v.user(), null, List.of()));
                if (countsAsActivity(request)) {
                    tokenProvider.markActive(v.user());
                }
            });
        }
        filterChain.doFilter(request, response);
    }

    // Corpos fixos (texto literal, nada da requisição entra neles)
    private static final String PROFILE_INCOMPLETE = """
            {"status":403,"title":"Forbidden","code":"profile_incomplete","detail":"Complete seu cadastro para continuar."}""";
    private static final String DOCUMENT_REQUIRED = """
            {"status":403,"title":"Forbidden","code":"document_required",\
            "detail":"Informe seu CPF para continuar."}""";
    private static final String MFA_SETUP_REQUIRED = """
            {"status":403,"title":"Forbidden","code":"mfa_setup_required",\
            "detail":"Ative a verificação em duas etapas para continuar."}""";
    private static final String TERMS_OUTDATED = """
            {"status":403,"title":"Forbidden","code":"terms_outdated",\
            "detail":"Os termos de uso mudaram: aceite a nova versão para continuar."}""";

    private static void forbid(HttpServletResponse response, String body) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(body);
    }

    /**
     * O que mantém a sessão aberta (30 min sem atividade a fecham): requisição que altera algo e o sinal de vida do
     * app. Leituras (GET) não contam: o app consulta sozinho (novela, saldo) com a pessoa longe. Renovar e sair também
     * não.
     */
    static boolean countsAsActivity(HttpServletRequest request) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if (path.equals(AUTH_PREFIX + "activity")) {
            return true;
        }
        return !("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method))
                && !path.equals(AUTH_PREFIX + "refresh") && !path.equals(AUTH_PREFIX + "logout");
    }

    /** Com o cadastro pendente: completar o cadastro e as rotas de sessão (renovar, sair). */
    static boolean allowedWhilePending(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith(AUTH_PREFIX) || path.equals("/api/v1/profile/complete");
    }

    /** Sem CPF: informar o CPF e as rotas de sessão (renovar, sair). */
    static boolean allowedWhileDocumentPending(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith(AUTH_PREFIX) || path.equals("/api/v1/profile/document");
    }

    /** Com termos novos: aceitar, ler o próprio perfil e as rotas de sessão. */
    static boolean allowedWhileTermsPending(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith(AUTH_PREFIX)
                || path.equals("/api/v1/profile/accept-terms")
                || "GET".equals(request.getMethod()) && path.equals("/api/v1/profile");
    }

    /** Sem MFA (obrigatório): configurar o MFA, ler o próprio perfil (o e-mail da tela) e as rotas de sessão. */
    static boolean allowedWhileMfaPending(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith(AUTH_PREFIX)
                || path.equals(MFA_PATH) || path.startsWith(MFA_PATH + "/")
                || "GET".equals(request.getMethod()) && path.equals("/api/v1/profile");
    }
}
