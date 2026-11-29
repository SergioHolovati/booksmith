package com.booksmith.identity.internal.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByDocument(String document);

    /** Contas com o CPF guardado mas ainda não conferido (o fornecedor estava fora do ar ou sem contrato). */
    java.util.List<User> findTop50ByDocumentIsNotNullAndDocumentVerifiedAtIsNullAndDocumentStatusIsNull();

    boolean existsByUsernameIgnoreCase(String username);

    Optional<User> findByGoogleSubject(String googleSubject);
}
