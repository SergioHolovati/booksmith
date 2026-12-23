package com.booksmith.identity.api;

import java.util.Optional;
import java.util.UUID;

/** Dados da conta que outros módulos podem ler (ex.: o suporte responde no e-mail cadastrado). */
public interface UserDirectory {

    /** E-mail cadastrado da conta, se ela existe. */
    Optional<String> email(UUID userId);

    /** Nome que vai como autor nos livros exportados (o de exibição, ou o nome de usuário). */
    Optional<String> displayName(UUID userId);

    /**
     * Nome público (Estante): o nome de autor do perfil; vazio sem perfil. Nunca o nome real nem o nome de usuário
     * (que, sem escolha, é o começo do e-mail): há menores de idade no app.
     */
    Optional<String> publicName(UUID userId);

    /**
     * Idade em anos completos pela data de nascimento do cadastro (que a pessoa não pode trocar); vazio se a conta não
     * existe ou ainda não informou a data (login pelo Google sem o cadastro completo).
     */
    Optional<Integer> age(UUID userId);

    /**
     * A conta tem CPF (conferido ou não). Opcional desde 23/12/2026: sem CPF, a Estante mostra só obras Livre e
     * pagar pede o CPF na hora.
     */
    default boolean hasDocument(UUID userId) {
        return ageVerified(userId);
    }

    /** A idade foi confirmada: o CPF foi conferido na Receita com a data de nascimento do cadastro. */
    boolean ageVerified(UUID userId);

    /**
     * O CPF basta para assinar e comprar créditos: conferido na Receita ou, enquanto a conferência não é exigida
     * ({@code CPF_REQUIRE_VERIFIED=false}, desde 12/12/2026), com os dígitos certos na conta.
     */
    default boolean documentAccepted(UUID userId) {
        return ageVerified(userId);
    }

    /** O idioma da conta ({@code pt-BR} ou {@code en}); vazio se ainda não escolheu (vale o português). */
    default Optional<String> locale(UUID userId) {
        return Optional.empty();
    }

    /**
     * Quem paga, para a cobrança (Pix do Asaas exige nome e CPF do pagador): o nome do cadastro (o conferido na
     * Receita, quando houver) e o CPF só com dígitos. Vazio sem CPF. Nunca vai para log nem para a tela.
     */
    default Optional<Payer> payer(UUID userId) {
        return Optional.empty();
    }

    record Payer(String name, String cpf, String email) {
    }

    /** A conta de um e-mail (o backoffice concede planos pelo e-mail do cliente). */
    Optional<UUID> idByEmail(String email);
}
