package com.booksmith.identity.internal.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * "Vincular ao Google" no perfil: o app abre {@code /oauth2/authorization/google?link=<tíquete>}. O tíquete fica na
 * sessão HTTP do fluxo OAuth (a mesma que guarda o {@code state}) até o Google voltar; aí o
 * {@link OAuth2SuccessHandler} liga a conta Google à conta do tíquete, em vez de entrar pela conta do e-mail.
 * Sem {@code link}, o pedido é um login comum e um tíquete antigo é descartado.
 */
class GoogleLinkIntentFilter extends OncePerRequestFilter {

    static final String ATTRIBUTE = "booksmith.googleLinkTicket";
    /** Código de convite para criar a conta pelo Google (beta fechado). */
    static final String INVITE_ATTRIBUTE = "booksmith.googleInvite";
    /**
     * Login pelo app Android: o app abre o Google no navegador do celular (o Google recusa login dentro de app) e manda
     * {@code app_challenge}, o SHA-256 (hex) de um segredo que só ele guarda. A volta vai para o endereço do app
     * ({@link #APP_RETURN}) e o código de uso único só abre a sessão com o segredo: outro app que se registre no mesmo
     * endereço e pegue o código não consegue usá-lo.
     */
    static final String APP_CHALLENGE_ATTRIBUTE = "booksmith.googleAppChallenge";
    /** Endereço que o app Android atende; o app troca por https://booksmith.com.br com o mesmo caminho. */
    static final String APP_RETURN = "br.com.booksmith.app://open";
    private static final java.util.regex.Pattern CHALLENGE = java.util.regex.Pattern.compile("[0-9a-f]{64}");
    private static final String START = "/oauth2/authorization/google";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !START.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        remember(request, "link", ATTRIBUTE);
        remember(request, "invite", INVITE_ATTRIBUTE);
        String challenge = request.getParameter("app_challenge");
        if (challenge != null && CHALLENGE.matcher(challenge).matches()) {
            request.getSession(true).setAttribute(APP_CHALLENGE_ATTRIBUTE, challenge);
        } else {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.removeAttribute(APP_CHALLENGE_ATTRIBUTE);
            }
        }
        chain.doFilter(request, response);
    }

    /** A prova do app Android guardada no começo do fluxo, ou null quando o login começou no navegador. */
    static String appChallenge(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (String) session.getAttribute(APP_CHALLENGE_ATTRIBUTE);
    }

    /** Para onde voltar: o endereço do app quando o login começou nele, senão o site. */
    static String returnBase(HttpServletRequest request, String frontendUrl) {
        return appChallenge(request) != null ? APP_RETURN : frontendUrl;
    }

    /** Guarda o parâmetro na sessão do fluxo OAuth; sem ele, tira o de uma tentativa anterior. */
    private static void remember(HttpServletRequest request, String parameter, String attribute) {
        String value = request.getParameter(parameter);
        if (value != null && !value.isBlank() && value.length() <= 200) {
            request.getSession(true).setAttribute(attribute, value);
        } else {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.removeAttribute(attribute);
            }
        }
    }

    /** O tíquete guardado no começo do fluxo, ou null num login comum. */
    static String ticket(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (String) session.getAttribute(ATTRIBUTE);
    }

    /** O código de convite do "Criar conta com Google", ou null. */
    static String invite(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (String) session.getAttribute(INVITE_ATTRIBUTE);
    }
}
