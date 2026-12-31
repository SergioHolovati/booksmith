package com.booksmith.identity.internal.auth;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.internal.IdentityProperties;
import com.booksmith.identity.internal.security.JwtTokenProvider;
import com.booksmith.identity.internal.security.JwtTokenProvider.IssuedToken;
import com.booksmith.identity.internal.invite.InviteService;
import com.booksmith.identity.internal.mfa.MfaService;
import com.booksmith.identity.internal.security.BreachedPasswords;
import com.booksmith.identity.internal.security.OneTimeLoginCodes;
import com.booksmith.identity.internal.terms.TermsService;
import com.booksmith.identity.internal.security.SecurityProperties;
import com.booksmith.identity.internal.security.SessionRegistry;
import com.booksmith.identity.internal.user.AuthProvider;
import com.booksmith.identity.internal.user.PasswordResetToken;
import com.booksmith.identity.internal.user.PasswordResetTokenRepository;
import com.booksmith.identity.internal.user.TokenHasher;
import com.booksmith.identity.internal.user.User;
import com.booksmith.identity.internal.user.UserRepository;
import com.booksmith.notification.api.EmailSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Duration EMAIL_CODE_TTL = Duration.ofMinutes(15);
    private static final Duration RESET_TOKEN_TTL = Duration.ofMinutes(30);
    private static final int EMAIL_CODE_LENGTH = 6;
    /** Espera mínima entre dois envios do código de verificação. */
    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final SessionRegistry sessionRegistry;
    private final EmailSender emailSender;
    private final SecurityProperties securityProperties;
    private final IdentityProperties identityProperties;
    private final LoginGuard loginGuard;
    private final OneTimeLoginCodes loginCodes;
    private final MfaService mfaService;
    private final InviteService inviteService;
    private final TermsService termsService;
    private final Turnstile turnstile;
    private final BreachedPasswords breachedPasswords;
    private final com.booksmith.identity.internal.document.DocumentService documents;
    private final com.booksmith.identity.api.AccountBans bans;
    private final Clock clock;
    /** De onde veio cada cadastro (medição do começo); opcional nos testes. */
    private com.booksmith.identity.internal.growth.SignupOrigins signupOrigins;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSignupOrigins(com.booksmith.identity.internal.growth.SignupOrigins signupOrigins) {
        this.signupOrigins = signupOrigins;
    }

    /**
     * Login com senha. Com 5 erros seguidos na conta, bloqueia por 15 minutos (429 {@code login_locked}). Com a
     * senha certa mas o e-mail ainda não confirmado, 403 {@code email_not_verified} (o app leva para a tela do
     * código). Aparelho novo gera aviso por e-mail. Depois de 3 erros, só confere a senha com o desafio anti-robô
     * resolvido (403 {@code captcha_required}).
     */
    @Transactional
    public Session login(String email, String password, String userAgent) {
        return login(email, password, null, userAgent);
    }

    @Transactional
    public Session login(String email, String password, String captchaToken, String userAgent) {
        loginGuard.checkNotLocked(email);
        if (loginGuard.needsCaptcha(email)) {
            turnstile.require(captchaToken);
        }
        User found = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (found == null || found.getPasswordHash() == null || !passwordEncoder.matches(password, found.getPasswordHash())) {
            loginGuard.recordFailure(email, found);
            throw ApiException.unauthorized("E-mail ou senha inválidos.").withMessageKey("invalid_credentials");
        }
        loginGuard.recordSuccess(email);
        if (!found.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "email_not_verified",
                    "Confirme seu e-mail para entrar: digite o código que enviamos.");
        }
        // Antes do desafio do MFA: conta banida nem recebe código
        requireNotBanned(found.getId());
        requireNoMfa(found);
        return open(found, userAgent);
    }

    /**
     * Conta banida (conduta) não entra: 403 {@code account_banned} com o motivo. Vale para senha, Google, MFA e
     * renovação de sessão.
     */
    private void requireNotBanned(UUID userId) {
        bans.ban(userId).ifPresent(ban -> {
            throw new ApiException(HttpStatus.FORBIDDEN, "account_banned",
                    "Esta conta foi suspensa por descumprir as regras de uso. Fale com o suporte se quiser contestar.",
                    java.util.Map.of("reason", ban.reason() == null ? "" : ban.reason()));
        });
    }

    /** Com verificação em duas etapas, a senha (ou o Google) certa abre um desafio, não a sessão. */
    private void requireNoMfa(User user) {
        if (mfaService.enabled(user.getId())) {
            MfaService.Challenge challenge = mfaService.challenge(user.getId());
            throw new ApiException(HttpStatus.FORBIDDEN, "mfa_required", "Digite o código da verificação em duas etapas.",
                    java.util.Map.of("challenge", challenge.id(), "methods", challenge.methods()));
        }
    }

    /**
     * Segunda etapa do login: o código (app, e-mail ou recuperação) do desafio abre a sessão.
     *
     * @throws ApiException 401 {@code mfa_challenge_expired}; 422 {@code mfa_code_invalid}
     */
    @Transactional
    public Session completeMfa(String challenge, String code, String userAgent) {
        UUID userId = mfaService.verifyChallenge(challenge, code);
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        return open(user, userAgent);
    }

    /** Segunda etapa por e-mail: manda o código do desafio. */
    public void sendMfaEmail(String challenge) {
        mfaService.sendChallengeEmail(challenge);
    }

    /**
     * Troca o código de uso único do login com Google pela sessão (o código vale 60 segundos e uma vez só).
     *
     * @throws ApiException 401 se o código não existe, venceu ou já foi usado
     */
    @Transactional
    public Session exchangeGoogleCode(String code, String userAgent) {
        return exchangeGoogleCode(code, null, userAgent);
    }

    /** {@code appVerifier}: o segredo do app Android, quando o login com Google começou nele (ver OneTimeLoginCodes). */
    public Session exchangeGoogleCode(String code, String appVerifier, String userAgent) {
        User user = loginCodes.consume(code, appVerifier)
                .flatMap(userRepository::findById)
                .orElseThrow(() -> ApiException.unauthorized("O login com Google expirou. Tente de novo.")
                        .withMessageKey("google_login_expired"));
        requireNotBanned(user.getId());
        requireNoMfa(user);
        return open(user, userAgent);
    }

    private Session open(User user, String userAgent) {
        requireNotBanned(user.getId());
        user.setLastLoginAt(Instant.now(clock));
        loginGuard.noteDevice(user, userAgent);
        log.info("Login realizado para userId: {}", user.getId());
        return session(user, tokenProvider.issue(user, userAgent));
    }

    /**
     * Manda um código novo para confirmar o e-mail. Responde igual exista ou não a conta (não revela cadastros);
     * só envia se a conta existe, ainda não foi confirmada e o último envio tem mais de 60 segundos.
     */
    @Transactional
    public void resendVerification(String email) {
        Instant now = Instant.now(clock);
        userRepository.findByEmailIgnoreCase(email)
                .filter(user -> !user.isEmailVerified())
                .filter(user -> user.getEmailVerificationExpiresAt() == null
                        || !now.isBefore(user.getEmailVerificationExpiresAt().minus(EMAIL_CODE_TTL).plus(RESEND_COOLDOWN)))
                .ifPresent(user -> {
                    String code = TokenHasher.randomCode(EMAIL_CODE_LENGTH);
                    user.setEmailVerificationCodeHash(TokenHasher.sha256(code));
                    user.setEmailVerificationExpiresAt(now.plus(EMAIL_CODE_TTL));
                    loginGuard.resetVerificationFailures(user.getId());
                    emailSender.sendEmailVerification(user.getEmail(), code);
                });
    }

    /**
     * Completa o cadastro de quem entrou pelo Google: data de nascimento (com a idade mínima) e nome de usuário.
     * Devolve um token novo na mesma sessão, já sem o cadastro pendente.
     *
     * @throws ApiException 409 {@code profile_already_complete}; 422 {@code age_below_minimum} (encerra as sessões)
     */
    @Transactional
    public Session completeProfile(UUID userId, String sessionId, LocalDate birthDate, String username,
                                   Boolean acceptTerms) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        if (user.getBirthDate() != null) {
            throw ApiException.conflict("profile_already_complete", "O cadastro já está completo.", java.util.Map.of());
        }
        termsService.requireAccepted(acceptTerms);
        if (Period.between(birthDate, LocalDate.now(clock)).getYears() < identityProperties.minimumAge()) {
            sessionRegistry.endAll(userId, null);
            log.info("Cadastro pelo Google recusado pela idade mínima para userId: {}", userId);
            throw ApiException.unprocessable("age_below_minimum",
                    "É preciso ter pelo menos %d anos para usar o Booksmith.".formatted(identityProperties.minimumAge())).withMessageKey("age_below_minimum.2")
                    .withArgs(identityProperties.minimumAge());
        }
        user.setBirthDate(birthDate);
        if (username != null && !username.isBlank()) {
            user.setUsername(username.strip());
        }
        termsService.accept(user);
        log.info("Cadastro completado para userId: {}", userId);
        return session(user, tokenProvider.reissue(user, sessionId));
    }

    /**
     * O CPF de quem ainda não tem (conta antiga ou cadastro pelo Google): confere com a data de nascimento da conta e
     * devolve um token novo na mesma sessão, já sem a pendência.
     */
    @Transactional
    public Session attachDocument(UUID userId, String sessionId, String cpf) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        if (user.getDocument() != null) {
            throw ApiException.conflict("document_already_set", "O CPF já está na conta. Para trocar, fale com o suporte.",
                    java.util.Map.of());
        }
        documents.attach(user, cpf);
        log.info("CPF informado para userId: {}", userId);
        return session(user, tokenProvider.reissue(user, sessionId));
    }

    /** Versão nova dos termos: aceita e devolve um token novo na mesma sessão, já sem a pendência. */
    @Transactional
    public Session acceptTerms(UUID userId, String sessionId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        termsService.accept(user);
        return session(user, tokenProvider.reissue(user, sessionId));
    }

    @Transactional
    public void register(Registration registration) {
        register(registration, null);
    }

    /** Como acima, guardando de onde veio o cadastro (utm do link) quando a conta é criada. */
    @Transactional
    public void register(Registration registration, com.booksmith.identity.internal.growth.SignupOrigins.Origin origin) {
        termsService.requireAccepted(registration.acceptTerms());

        LocalDate today = LocalDate.now(clock);
        if (Period.between(registration.birthDate(), today).getYears() < identityProperties.minimumAge()) {
            throw ApiException.unprocessable("age_below_minimum",
                    "É preciso ter pelo menos %d anos para criar uma conta.".formatted(identityProperties.minimumAge())).withMessageKey("age_below_minimum.1")
                    .withArgs(identityProperties.minimumAge());
        }

        // E-mail já cadastrado: a resposta é a mesma de um cadastro novo (não conta a ninguém quem tem conta aqui) e
        // o dono do e-mail recebe um aviso para entrar ou trocar a senha.
        var existing = userRepository.findByEmailIgnoreCase(registration.email().trim());
        if (existing.isPresent()) {
            User owner = existing.get();
            emailSender.sendSecurityNotice(owner.getEmail(),
                    com.booksmith.common.i18n.AppMessages.get(owner.getLocale(), "already_registered.title"),
                    com.booksmith.common.i18n.AppMessages.get(owner.getLocale(), "already_registered.body"));
            log.info("Cadastro com e-mail que já tem conta; aviso enviado a userId: {}", owner.getId());
            return;
        }

        // Beta fechado: gasta um uso do convite (mesma transação: se o cadastro falhar, o uso volta)
        UUID invite = inviteService.redeem(registration.inviteCode());
        breachedPasswords.requireNotBreached(registration.password());

        String code = TokenHasher.randomCode(EMAIL_CODE_LENGTH);
        User draft = User.builder().birthDate(registration.birthDate()).build();
        // Por último: é a única conferência que custa (consulta na Receita). Opcional desde 23/12/2026
        if (registration.cpf() != null && !registration.cpf().isBlank()) {
            documents.attach(draft, registration.cpf());
        }
        User user = userRepository.save(User.builder()
                .inviteCodeId(invite)
                .firstName(registration.firstName())
                .lastName(registration.lastName())
                .username(registration.username())
                .email(registration.email().trim())
                .passwordHash(passwordEncoder.encode(registration.password()))
                .birthDate(registration.birthDate())
                .document(draft.getDocument())
                .documentVerifiedAt(draft.getDocumentVerifiedAt())
                .documentStatus(draft.getDocumentStatus())
                .documentName(draft.getDocumentName())
                .provider(AuthProvider.LOCAL)
                // O idioma em que a pessoa se cadastrou (o app manda o que está em uso no aparelho)
                .locale(com.booksmith.common.i18n.AppLocale.current())
                .emailVerificationCodeHash(TokenHasher.sha256(code))
                .emailVerificationExpiresAt(Instant.now(clock).plus(EMAIL_CODE_TTL))
                .build());
        termsService.accept(user);
        if (signupOrigins != null && origin != null) {
            userRepository.flush(); // a origem vai por SQL e aponta para a conta: ela precisa estar no banco
            signupOrigins.record(user.getId(), origin);
        }

        emailSender.sendEmailVerification(user.getEmail(), code);
        log.info("Cadastro realizado para userId: {}", user.getId());
    }

    /**
     * Confirma o e-mail pelo código. Com 5 códigos errados, o código atual deixa de valer (422
     * {@code verification_code_exhausted}) e a pessoa pede outro: sem isso, dava para tentar à vontade trocando de IP.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void verifyEmail(String email, String code) {
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(AuthService::invalidVerificationCode);
        if (user.isEmailVerified()) {
            return;
        }

        boolean matches = user.getEmailVerificationCodeHash() != null
                && user.getEmailVerificationCodeHash().equals(TokenHasher.sha256(code.toUpperCase()));
        boolean valid = user.getEmailVerificationExpiresAt() != null
                && Instant.now(clock).isBefore(user.getEmailVerificationExpiresAt());
        if (!matches || !valid) {
            if (user.getEmailVerificationCodeHash() != null && loginGuard.recordVerificationFailure(user.getId())) {
                user.setEmailVerificationCodeHash(null);
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "verification_code_exhausted",
                        "Muitos códigos errados. Peça um código novo.");
            }
            throw invalidVerificationCode();
        }

        loginGuard.resetVerificationFailures(user.getId());
        user.setEmailVerified(true);
        user.setEmailVerificationCodeHash(null);
        user.setEmailVerificationExpiresAt(null);
    }

    /** Renova pelo refresh token do cookie: token de acesso novo e refresh token novo (o antigo deixa de valer). */
    @Transactional(readOnly = true)
    public Session refresh(String refreshToken) {
        var candidate = tokenProvider.verifyForRefresh(refreshToken);
        User user = userRepository.findById(candidate.userId())
                .orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        requireNotBanned(user.getId());
        return session(user, tokenProvider.refresh(candidate, user));
    }

    /** Encerra a sessão pelo refresh token (cookie) e/ou pelo token de acesso; qualquer um basta. */
    public void logout(String refreshToken, String accessToken) {
        tokenProvider.logout(refreshToken, accessToken);
    }

    /** Sessões abertas do usuário: a atual primeiro, depois da usada mais recentemente para a mais antiga. */
    public List<DeviceSession> sessions(UUID userId, String currentSessionId) {
        return sessionRegistry.list(userId).stream()
                .map(info -> new DeviceSession(info.id(), DeviceLabel.describe(info.userAgent()),
                        info.createdAt(), info.lastActiveAt(), info.id().equals(currentSessionId)))
                .sorted(Comparator.comparing(DeviceSession::current).reversed())
                .toList();
    }

    public void endSession(UUID userId, String sessionId) {
        if (!sessionRegistry.end(userId, sessionId)) {
            throw ApiException.notFound("session_not_found", "Sessão não encontrada.");
        }
        log.info("Sessão encerrada pelo usuário userId: {}", userId);
    }

    /** "Sair de todos os outros aparelhos": mantém só a sessão de onde veio o pedido. */
    public int endOtherSessions(UUID userId, String currentSessionId) {
        int ended = sessionRegistry.endAll(userId, currentSessionId);
        log.info("{} sessões encerradas pelo usuário userId: {}", ended, userId);
        return ended;
    }

    /** Sempre responde igual, exista ou não a conta, para não revelar e-mails cadastrados. */
    @Transactional
    public void forgotPassword(String email) {
        userRepository.findByEmailIgnoreCase(email).ifPresent(user -> {
            String token = TokenHasher.randomUrlToken();
            passwordResetTokenRepository.save(PasswordResetToken.builder()
                    .userId(user.getId())
                    .tokenHash(TokenHasher.sha256(token))
                    .expiresAt(Instant.now(clock).plus(RESET_TOKEN_TTL))
                    .build());
            emailSender.sendPasswordReset(user.getEmail(),
                    securityProperties.frontendUrl() + "/reset-password?token=" + token);
        });
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        Instant now = Instant.now(clock);
        PasswordResetToken resetToken = passwordResetTokenRepository.findByTokenHash(TokenHasher.sha256(token))
                .filter(t -> t.isUsable(now))
                .orElseThrow(() -> ApiException.unprocessable("reset_token_invalid",
                        "Link de redefinição inválido ou expirado. Peça um novo.").withMessageKey("reset_token_invalid.2"));
        breachedPasswords.requireNotBreached(newPassword);

        User user = userRepository.findById(resetToken.getUserId())
                .orElseThrow(() -> ApiException.unprocessable("reset_token_invalid", "Conta não encontrada.").withMessageKey("reset_token_invalid.1"));
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        resetToken.setUsedAt(now);
        // Quem redefine a senha pode estar recuperando a conta: nenhum aparelho continua conectado
        int ended = sessionRegistry.endAll(user.getId(), null);
        log.info("Senha redefinida para userId: {}; {} sessões encerradas", user.getId(), ended);
    }

    /**
     * Troca a senha de quem está logado: pede a senha atual (com o mesmo bloqueio do login depois de 5 erros) e
     * encerra os outros aparelhos; este continua conectado.
     *
     * @throws ApiException 422 {@code password_current_invalid} se a senha atual não confere, {@code password_none} se
     *                      a conta só entra pelo Google (crie a senha por "Esqueci minha senha")
     */
    @Transactional
    public int changePassword(UUID userId, String sessionId, String currentPassword, String newPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("Usuário não encontrado.").withMessageKey("user_not_found"));
        if (user.getPasswordHash() == null) {
            throw ApiException.unprocessable("password_none",
                    "Sua conta entra pelo Google. Para criar uma senha, use \"Esqueci minha senha\" no login.");
        }
        loginGuard.checkNotLocked(user.getEmail());
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            loginGuard.recordFailure(user.getEmail(), user);
            throw ApiException.unprocessable("password_current_invalid", "A senha atual não confere.");
        }
        loginGuard.recordSuccess(user.getEmail());
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw ApiException.unprocessable("password_same", "A senha nova precisa ser diferente da atual.");
        }
        breachedPasswords.requireNotBreached(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        int ended = sessionRegistry.endAll(userId, sessionId);
        log.info("Senha trocada pelo perfil para userId: {}; {} outras sessões encerradas", userId, ended);
        return ended;
    }

    private static ApiException invalidVerificationCode() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "verification_code_invalid",
                "Código de verificação inválido ou expirado.");
    }

    /** {@code inviteCode}: obrigatório no beta fechado. {@code acceptTerms}: precisa ser {@code true}. */
    /** {@code cpf}: obrigatório na API (29/11/2026); conferido com a data de nascimento antes de criar a conta. */
    public record Registration(String firstName, String lastName, String username, String email,
                               String password, LocalDate birthDate, String inviteCode, Boolean acceptTerms,
                               String cpf) {

        public Registration(String firstName, String lastName, String username, String email, String password,
                            LocalDate birthDate) {
            this(firstName, lastName, username, email, password, birthDate, null, true, null);
        }

        public Registration(String firstName, String lastName, String username, String email, String password,
                            LocalDate birthDate, String inviteCode) {
            this(firstName, lastName, username, email, password, birthDate, inviteCode, true, null);
        }

        public Registration(String firstName, String lastName, String username, String email, String password,
                            LocalDate birthDate, String inviteCode, Boolean acceptTerms) {
            this(firstName, lastName, username, email, password, birthDate, inviteCode, acceptTerms, null);
        }
    }

    /**
     * A sessão aberta e o que ainda falta, na ordem em que o app resolve: completar o cadastro (Google), aceitar a
     * versão nova dos termos e ativar o MFA obrigatório.
     */
    private Session session(User user, IssuedToken token) {
        boolean profileDone = user.getBirthDate() != null && user.getDocument() != null;
        boolean termsPending = profileDone && termsService.pending(user);
        boolean mfaPending = profileDone && !termsPending && mfaService.setupPending(user.getId());
        return new Session(user, token, termsPending, mfaPending);
    }

    public record Session(User user, IssuedToken token, boolean termsPending, boolean mfaPending) {
    }

    public record DeviceSession(String id, String device, Instant createdAt, Instant lastActiveAt,
                                boolean current) {
    }
}
