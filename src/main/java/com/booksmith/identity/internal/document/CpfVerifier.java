package com.booksmith.identity.internal.document;

import java.time.LocalDate;

/**
 * Confere um CPF numa base oficial (Receita, pelo Serpro): existe, a data de nascimento bate e a situação permite
 * usar. Trocar de fornecedor é trocar a implementação ({@code booksmith.cpf.provider}).
 */
public interface CpfVerifier {

    /** {@code serpro}, {@code fake} (desenvolvimento) ou {@code off} (sem contrato: só os dígitos). */
    String provider();

    Result verify(String cpf, LocalDate birthDate);

    enum Outcome {
        /** Existe, a data bate e a situação permite usar. */
        VERIFIED,
        /** A data de nascimento não é a da Receita. */
        BIRTH_MISMATCH,
        /** O CPF não existe na Receita. */
        NOT_FOUND,
        /** Titular falecido, nulo ou cancelado. */
        IRREGULAR,
        /** Fornecedor fora do ar, sem contrato ou desligado: confere depois. */
        UNAVAILABLE
    }

    /** {@code name} e {@code status} (descrição da situação) só quando a Receita respondeu. */
    record Result(Outcome outcome, String name, String status) {

        static Result of(Outcome outcome) {
            return new Result(outcome, null, null);
        }
    }
}
