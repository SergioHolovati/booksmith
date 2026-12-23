package com.booksmith.identity.web;

import com.booksmith.identity.internal.auth.AuthService;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

final class AuthDtos {

    static final String PASSWORD_PATTERN = "^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z])(?=.*[@#$%^&+=!])(?=\\S+$).{8,}$";
    static final String PASSWORD_MESSAGE =
            "A senha precisa ter 8+ caracteres, com maiúscula, minúscula, número e caractere especial (@#$%^&+=!).";

    private AuthDtos() {
    }

    record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password,
            @Size(max = 2048) String captchaToken) {
    }

    record RegisterRequest(
            @NotBlank(message = "Informe o nome.") @Size(min = 2, max = 100) String firstName,
            @Size(max = 100) String lastName,
            @Size(max = 40) @Pattern(regexp = "^[a-zA-Z0-9._-]*$", message = "Use letras, números, ponto, hífen ou _.")
            String username,
            @NotBlank(message = "Informe o e-mail.") @Email(message = "E-mail inválido.") String email,
            @NotBlank @Pattern(regexp = PASSWORD_PATTERN, message = PASSWORD_MESSAGE) String password,
            @NotNull(message = "Informe a data de nascimento.") @Past LocalDate birthDate,
            @Size(max = 40) String inviteCode,
            Boolean acceptTerms,
            // Opcional desde 23/12/2026: sem CPF, a Estante mostra só obras Livre; pagar pede o CPF na hora
            @Size(max = 20) String cpf,
            @Size(max = 200) String utmSource, @Size(max = 200) String utmCampaign,
            @Size(max = 200) String utmContent) {

        /** De onde veio o cadastro (os parâmetros utm do link), para a medição do começo. */
        com.booksmith.identity.internal.growth.SignupOrigins.Origin origin() {
            return new com.booksmith.identity.internal.growth.SignupOrigins.Origin(utmSource, utmCampaign, utmContent);
        }

        AuthService.Registration toRegistration() {
            String effectiveUsername = username == null || username.isBlank()
                    ? email.substring(0, email.indexOf('@'))
                    : username;
            return new AuthService.Registration(firstName.trim(), lastName == null ? null : lastName.trim(),
                    effectiveUsername, email, password, birthDate, inviteCode, acceptTerms, cpf);
        }
    }

    record VerifyEmailRequest(
            @NotBlank @Email String email,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9]{6}", message = "O código tem 6 caracteres.") String code) {
    }

    record ForgotPasswordRequest(@NotBlank @Email String email) {
    }

    /** {@code verifier}: o segredo do app Android quando o login com Google começou nele; null no navegador. */
    record GoogleExchangeRequest(@NotBlank @Size(max = 200) String code, @Size(max = 200) String verifier) {
    }

    record MfaVerifyRequest(@NotBlank @Size(max = 200) String challenge,
                            @NotBlank(message = "Digite o código.") @Size(max = 20) String code) {
    }

    record MfaChallengeRequest(@NotBlank @Size(max = 200) String challenge) {
    }

    record CompleteProfileRequest(
            @NotNull(message = "Informe a data de nascimento.") @Past LocalDate birthDate,
            @Size(min = 2, max = 40, message = "O nome de usuário tem de 2 a 40 caracteres.")
            @Pattern(regexp = "^[a-zA-Z0-9._-]*$", message = "Use letras, números, ponto, hífen ou _.")
            String username,
            Boolean acceptTerms) {
    }

    record DocumentRequest(@NotBlank(message = "Informe o CPF.") @Size(max = 20) String cpf) {
    }

    record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank @Pattern(regexp = PASSWORD_PATTERN, message = PASSWORD_MESSAGE) String password) {
    }

    record SessionResponse(String accessToken, String tokenType, long expiresIn, UserSummary user) {

        static SessionResponse from(AuthService.Session session) {
            var user = session.user();
            return new SessionResponse(
                    session.token().value(),
                    "Bearer",
                    session.token().expiresIn().toSeconds(),
                    new UserSummary(user.getId(), user.getUsername(), user.displayName(), user.isEmailVerified(),
                            user.getBirthDate() == null, false,
                            session.termsPending(), session.mfaPending(), user.getLocale()));
        }
    }

    /**
     * {@code profilePending}: conta nova do Google que ainda precisa completar o cadastro. {@code termsPending}: há
     * uma versão nova dos termos para aceitar. {@code mfaPending}: o MFA é obrigatório e a conta ainda não ativou
     * (só consegue configurar o MFA). Resolvem-se nessa ordem.
     */
    record UserSummary(UUID id, String username, String displayName, boolean emailVerified, boolean profilePending,
                       boolean documentPending, boolean termsPending, boolean mfaPending, String locale) {
    }
}
