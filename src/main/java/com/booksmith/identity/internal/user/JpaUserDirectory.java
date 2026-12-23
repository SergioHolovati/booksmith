package com.booksmith.identity.internal.user;

import com.booksmith.identity.api.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class JpaUserDirectory implements UserDirectory {

    private final UserRepository userRepository;
    private final com.booksmith.identity.internal.author.AuthorProfileRepository authorProfiles;
    private final java.time.Clock clock;
    private final com.booksmith.identity.internal.document.CpfProperties cpf;

    @Override
    @Transactional(readOnly = true)
    public Optional<String> locale(UUID userId) {
        return userRepository.findById(userId).map(User::getLocale);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Payer> payer(UUID userId) {
        return userRepository.findById(userId)
                .filter(user -> user.getDocument() != null && !user.getDocument().isBlank())
                .map(user -> new Payer(user.getDocumentName() != null && !user.getDocumentName().isBlank()
                        ? user.getDocumentName() : user.displayName(), user.getDocument(), user.getEmail()));
    }

    @Override
    public Optional<String> email(UUID userId) {
        return userRepository.findById(userId).map(User::getEmail);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> displayName(UUID userId) {
        return userRepository.findById(userId)
                .map(user -> user.displayName() == null || user.displayName().isBlank() ? user.getUsername() : user.displayName());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> publicName(UUID userId) {
        return authorProfiles.findById(userId)
                .map(com.booksmith.identity.internal.author.AuthorProfile::getPenName)
                .filter(name -> !name.isBlank());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Integer> age(UUID userId) {
        return userRepository.findById(userId).map(User::getBirthDate)
                .map(birth -> java.time.Period.between(birth, java.time.LocalDate.now(clock)).getYears());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean ageVerified(UUID userId) {
        return userRepository.findById(userId).map(user -> user.getDocumentVerifiedAt() != null).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasDocument(UUID userId) {
        return userRepository.findById(userId)
                .map(user -> user.getDocument() != null && !user.getDocument().isBlank())
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean documentAccepted(UUID userId) {
        // Sem exigir a conferência (até a Serpro entrar): o CPF com os dígitos certos já vale
        return userRepository.findById(userId)
                .map(user -> user.getDocumentVerifiedAt() != null
                        || !cpf.requireVerified() && user.getDocument() != null && !user.getDocument().isBlank())
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> idByEmail(String email) {
        return email == null ? Optional.empty() : userRepository.findByEmailIgnoreCase(email.strip()).map(User::getId);
    }
}
