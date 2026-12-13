package com.booksmith.identity.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.identity.internal.author.AuthorProfile;
import com.booksmith.identity.internal.author.ProfileService;
import com.booksmith.identity.internal.user.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/profile")
@RequiredArgsConstructor
class ProfileController {

    private final ProfileService profileService;
    private final CurrentUser currentUser;
    private final com.booksmith.identity.internal.auth.AuthService authService;

    /**
     * Completa o cadastro de quem entrou pelo Google (data de nascimento e nome de usuário). É a única rota liberada
     * enquanto o cadastro está pendente; devolve o token novo, já liberado.
     */
    @PostMapping("/complete")
    AuthDtos.SessionResponse complete(@RequestBody @Valid AuthDtos.CompleteProfileRequest request) {
        var user = currentUser.get();
        return AuthDtos.SessionResponse.from(authService.completeProfile(user.id(), user.sessionId(),
                request.birthDate(), request.username(), request.acceptTerms()));
    }

    /** O CPF de quem ainda não tem (verificação de idade): devolve o token novo, já sem a pendência. */
    @PostMapping("/document")
    AuthDtos.SessionResponse document(@RequestBody @Valid AuthDtos.DocumentRequest request) {
        var user = currentUser.get();
        return AuthDtos.SessionResponse.from(authService.attachDocument(user.id(), user.sessionId(), request.cpf()));
    }

    /** Versão nova dos termos: o aceite devolve o token novo, já liberado. */
    @PostMapping("/accept-terms")
    AuthDtos.SessionResponse acceptTerms() {
        var user = currentUser.get();
        return AuthDtos.SessionResponse.from(authService.acceptTerms(user.id(), user.sessionId()));
    }

    /** Troca a senha (pede a atual); os outros aparelhos saem da conta. */
    @PostMapping("/password")
    PasswordChanged changePassword(@RequestBody @Valid PasswordChange request) {
        var user = currentUser.get();
        return new PasswordChanged(authService.changePassword(user.id(), user.sessionId(), request.currentPassword(),
                request.newPassword()));
    }

    record PasswordChange(@NotBlank String currentPassword,
                          @NotBlank @jakarta.validation.constraints.Pattern(regexp = AuthDtos.PASSWORD_PATTERN,
                                  message = AuthDtos.PASSWORD_MESSAGE) String newPassword) {
    }

    /** {@code endedSessions}: quantos outros aparelhos saíram da conta. */
    record PasswordChanged(int endedSessions) {
    }

    @GetMapping
    ProfileResponse get() {
        var profile = profileService.get(currentUser.id());
        return new ProfileResponse(
                UserView.from(profile.user()),
                profile.author().map(AuthorView::from).orElse(null));
    }

    /** {@code locale}: {@code pt-BR} ou {@code en}. */
    record LocaleRequest(String locale) {
    }

    record LocaleResponse(String locale) {
    }

    /** O idioma da conta (telas, e-mails e mensagens de erro). */
    @PutMapping("/locale")
    LocaleResponse setLocale(@RequestBody LocaleRequest request) {
        return new LocaleResponse(profileService.setLocale(currentUser.id(), request == null ? null : request.locale()));
    }

    @PostMapping("/author")
    @ResponseStatus(HttpStatus.CREATED)
    AuthorView createAuthor(@RequestBody @Valid AuthorProfileRequest request) {
        return AuthorView.from(profileService.createAuthor(currentUser.id(), request.toData()));
    }

    @PutMapping("/author")
    AuthorView updateAuthor(@RequestBody @Valid AuthorProfileRequest request) {
        return AuthorView.from(profileService.updateAuthor(currentUser.id(), request.toData()));
    }

    record AuthorProfileRequest(
            @NotBlank(message = "Informe o nome de autor.") @Size(max = 80) String penName,
            @NotBlank(message = "Escreva uma bio curta.") @Size(max = 2000) String bio,
            @NotBlank(message = "Informe o público.") String audience,
            @NotBlank(message = "Informe o idioma.") String language,
            @Size(max = 10) List<@Size(max = 300) String> socialLinks,
            @NotEmpty(message = "Escolha ao menos um gênero.") List<@Size(max = 60) String> bookGenres,
            List<@Size(max = 60) String> writingStyles,
            List<@Size(max = 120) String> authorReferences,
            String avatar) {

        ProfileService.AuthorData toData() {
            // O frontend reenvia a URL atual quando o avatar não muda; só data URLs são uploads novos
            String avatarDataUrl = avatar != null && avatar.startsWith("data:image") ? avatar : null;
            return new ProfileService.AuthorData(penName, bio, audience, language, socialLinks, bookGenres,
                    writingStyles, authorReferences, avatarDataUrl);
        }
    }

    record ProfileResponse(UserView user, AuthorView author) {
    }

    /**
     * {@code googleEmail}: a conta Google ligada (null se não está ligada ou foi ligada antes de guardarmos o e-mail).
     * {@code hasPassword}: sem senha, a conta só entra pelo Google (não dá para desligar).
     * {@code documentMasked}: o CPF com o meio escondido ("123.***.***-09"); o número inteiro nunca sai da API.
     */
    record UserView(UUID id, String username, String firstName, String lastName, String displayName,
                    String email, boolean emailVerified, LocalDate birthDate, boolean googleLinked,
                    String googleEmail, boolean hasPassword, String locale, String documentMasked) {

        static UserView from(User user) {
            return new UserView(user.getId(), user.getUsername(), user.getFirstName(), user.getLastName(),
                    user.displayName(), user.getEmail(), user.isEmailVerified(), user.getBirthDate(),
                    user.isGoogleLinked(), user.getGoogleEmail(), user.getPasswordHash() != null, user.getLocale(),
                    user.getDocument() == null ? null
                            : com.booksmith.identity.internal.document.Cpf.masked(user.getDocument()));
        }
    }

    record AuthorView(String penName, String bio, String avatarUrl, String audience, String language,
                      List<String> socialLinks, List<String> bookGenres, List<String> writingStyles,
                      List<String> authorReferences) {

        static AuthorView from(AuthorProfile profile) {
            return new AuthorView(profile.getPenName(), profile.getBio(), profile.getAvatarUrl(),
                    profile.getAudience(), profile.getLanguage(), profile.getSocialLinks(),
                    profile.getBookGenres(), profile.getWritingStyles(), profile.getAuthorReferences());
        }
    }
}
