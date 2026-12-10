package com.booksmith.identity.internal.document;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import com.booksmith.identity.internal.user.User;
import com.booksmith.identity.internal.user.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * O CPF da conta (verificação de idade, 29/11/2026): confere os dígitos, que não está em outra conta e, na Receita,
 * que existe e que a data de nascimento do cadastro bate. Com a Receita fora do ar (ou sem contrato), o CPF é
 * guardado sem conferência e conferido depois, a cada 30 minutos; a idade só vale como confirmada depois disso.
 */
@Slf4j
@Service
public class DocumentService {

    /** Com mais de um servidor, a tarefa agendada roda em um só (null nos testes de unidade: só roda). */
    private RunAlone runAlone;

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    private final CpfVerifier verifier;
    private final UserRepository users;
    private final Clock clock;

    DocumentService(CpfVerifier verifier, UserRepository users, Clock clock) {
        this.verifier = verifier;
        this.users = users;
        this.clock = clock;
    }

    /**
     * Confere e grava o CPF na conta (ainda não salva no cadastro; já existente ao completar). A data de nascimento
     * é a da conta.
     *
     * @throws ApiException 422 {@code cpf_invalid}, {@code cpf_birth_mismatch}, {@code cpf_not_found},
     *                      {@code cpf_irregular}; 409 {@code cpf_in_use}
     */
    @Transactional
    public void attach(User user, String raw) {
        String cpf = Cpf.normalize(raw);
        if (!Cpf.valid(cpf)) {
            throw ApiException.unprocessable("cpf_invalid", "Confira o CPF: os números não formam um CPF válido.");
        }
        if (cpf.equals(user.getDocument())) {
            return;
        }
        if (users.existsByDocument(cpf)) {
            throw ApiException.conflict("cpf_in_use",
                    "Este CPF já está em outra conta. Entre nela ou fale com o suporte.", Map.of());
        }
        if (user.getBirthDate() == null) {
            throw ApiException.unprocessable("birth_date_required", "Informe a data de nascimento antes do CPF.");
        }
        CpfVerifier.Result result = verifier.verify(cpf, user.getBirthDate());
        switch (result.outcome()) {
            case BIRTH_MISMATCH -> throw ApiException.unprocessable("cpf_birth_mismatch",
                    "A data de nascimento não confere com a do CPF na Receita Federal. Confira os dois.");
            case NOT_FOUND -> throw ApiException.unprocessable("cpf_not_found",
                    "Não encontramos este CPF na Receita Federal. Confira os números.");
            case IRREGULAR -> throw ApiException.unprocessable("cpf_irregular",
                    "Este CPF não está regular na Receita Federal e não pode ser usado.");
            case VERIFIED -> {
                user.setDocumentVerifiedAt(Instant.now(clock));
                user.setDocumentStatus(result.status());
                user.setDocumentName(result.name());
            }
            case UNAVAILABLE -> {
                user.setDocumentVerifiedAt(null);
                user.setDocumentStatus(null);
                user.setDocumentName(null);
            }
        }
        user.setDocument(cpf);
        log.info("CPF {} na conta ({}, {})", Cpf.masked(cpf), result.outcome(), verifier.provider());
    }

    /** Confere os CPFs guardados sem conferência, quando o fornecedor está ligado. */
    @Scheduled(fixedDelayString = "PT30M", initialDelayString = "PT2M")
    @Transactional
    public void recheck() {
        RunAlone.run(runAlone, "cpf-reconferir", Duration.ofMinutes(25), this::recheckHere);
    }

    private void recheckHere() {
        if ("off".equals(verifier.provider())) {
            return;
        }
        int done = 0;
        for (User user : users.findTop50ByDocumentIsNotNullAndDocumentVerifiedAtIsNullAndDocumentStatusIsNull()) {
            if (user.getBirthDate() == null) {
                continue;
            }
            CpfVerifier.Result result = verifier.verify(user.getDocument(), user.getBirthDate());
            switch (result.outcome()) {
                case VERIFIED -> {
                    user.setDocumentVerifiedAt(Instant.now(clock));
                    user.setDocumentStatus(result.status());
                    user.setDocumentName(result.name());
                }
                // Não bate ou não existe: a idade fica sem confirmação (o suporte resolve); não tenta de novo
                case BIRTH_MISMATCH -> user.setDocumentStatus("Data de nascimento divergente");
                case NOT_FOUND -> user.setDocumentStatus("CPF não encontrado");
                case IRREGULAR -> user.setDocumentStatus(result.status() == null ? "Irregular" : result.status());
                case UNAVAILABLE -> {
                    return;
                }
            }
            done++;
        }
        if (done > 0) {
            log.info("CPFs conferidos depois: {}", done);
        }
    }
}
