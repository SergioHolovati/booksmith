package com.booksmith.identity.internal.document;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;

/** Escolhe o verificador por {@code booksmith.cpf.provider}. Serpro sem chave vira {@code off}, com aviso no log. */
@Slf4j
@Configuration
class CpfVerifierConfig {

    @Bean
    CpfVerifier cpfVerifier(CpfProperties properties, JsonMapper jsonMapper, Clock clock) {
        String provider = properties.provider() == null ? "off" : properties.provider().toLowerCase(Locale.ROOT);
        return switch (provider) {
            case "serpro" -> {
                var serpro = properties.serpro();
                if (serpro == null || serpro.consumerKey() == null || serpro.consumerKey().isBlank()) {
                    log.warn("Verificação de CPF desligada: booksmith.cpf.provider=serpro, mas sem SERPRO_CONSUMER_KEY");
                    yield new Off();
                }
                yield new SerproCpfVerifier(serpro, jsonMapper, clock);
            }
            case "fake" -> new Fake();
            case "off" -> new Off();
            default -> throw new IllegalStateException("booksmith.cpf.provider desconhecido: " + provider);
        };
    }

    /** Sem contrato: nada é conferido fora daqui; a idade fica sem confirmação. */
    static final class Off implements CpfVerifier {

        @Override
        public String provider() {
            return "off";
        }

        @Override
        public Result verify(String cpf, LocalDate birthDate) {
            return Result.of(Outcome.UNAVAILABLE);
        }
    }

    /**
     * Desenvolvimento e testes automáticos: todo CPF com os dígitos certos existe e a data sempre bate, exceto os
     * que começam com 999 (data divergente), 998 (não existe) e 997 (situação irregular).
     */
    static final class Fake implements CpfVerifier {

        @Override
        public String provider() {
            return "fake";
        }

        @Override
        public Result verify(String cpf, LocalDate birthDate) {
            if (cpf.startsWith("999")) {
                return Result.of(Outcome.BIRTH_MISMATCH);
            }
            if (cpf.startsWith("998")) {
                return Result.of(Outcome.NOT_FOUND);
            }
            if (cpf.startsWith("997")) {
                return new Result(Outcome.IRREGULAR, "Nome do CPF " + Cpf.masked(cpf), "Nula");
            }
            return new Result(Outcome.VERIFIED, "Nome do CPF " + Cpf.masked(cpf), "Regular");
        }
    }
}
