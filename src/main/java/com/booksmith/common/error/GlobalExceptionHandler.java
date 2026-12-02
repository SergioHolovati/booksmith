package com.booksmith.common.error;

import com.booksmith.common.alerts.SecurityIncident;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.List;
import java.util.Map;

/**
 * Converte exceções em respostas RFC 9457. Mensagens de erros inesperados nunca vão para o cliente.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private final ApplicationEventPublisher events;
    private final MessageSource messages;

    public GlobalExceptionHandler(ApplicationEventPublisher events, MessageSource messages) {
        this.events = events;
        this.messages = messages;
    }

    /**
     * A mensagem no idioma do pedido: a tradução do código ({@code i18n/problems_en.properties}) ou, sem tradução, o
     * texto em português.
     */
    private String message(String code, String portuguese, Object... args) {
        return messages.getMessage(code, args, portuguese, LocaleContextHolder.getLocale());
    }

    @ExceptionHandler(ApiException.class)
    public ProblemDetail handleApiException(ApiException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(ex.getStatus(),
                message(ex.getMessageKey(), ex.getMessage(), ex.getArgs()));
        problem.setProperty("code", ex.getCode());
        ex.getProperties().forEach(problem::setProperty);
        return problem;
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail handleOptimisticLock(ObjectOptimisticLockingFailureException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                message("concurrent_modification",
                        "O recurso foi alterado por outra requisição. Recarregue e tente novamente."));
        problem.setProperty("code", "concurrent_modification");
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Erro inesperado", ex);
        events.publishEvent(new SecurityIncident(SecurityIncident.Kind.SERVER_ERROR, ex.getClass().getSimpleName()));
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                message("internal_error", "Erro inesperado. Tente novamente em instantes."));
        problem.setProperty("code", "internal_error");
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE,
                message("file_too_large",
                        "O arquivo é grande demais (o livro pronto em PDF vai até 100 MB; os outros arquivos, até 15 MB)."));
        problem.setProperty("code", "file_too_large");
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(problem);
    }

    /**
     * O envio chegou sem a parte do arquivo (corpo vazio ou cortado no caminho: rede do celular, arquivo da nuvem que
     * o aparelho não conseguiu ler). Fica no log com o que ajuda a achar a causa (sem o conteúdo nem o usuário).
     */
    @Override
    protected ResponseEntity<Object> handleMissingServletRequestPart(
            org.springframework.web.multipart.support.MissingServletRequestPartException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        if (request instanceof org.springframework.web.context.request.ServletWebRequest web) {
            var http = web.getRequest();
            log.warn("Envio sem a parte '{}': {} {} ({}, {} bytes, {}, agente {})", ex.getRequestPartName(),
                    http.getMethod(), http.getRequestURI(), http.getContentType(), http.getContentLengthLong(),
                    http.getProtocol(), String.valueOf(http.getHeader("User-Agent")).replaceAll("[\\r\\n]", " "));
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                message("upload_incomplete", "O arquivo não chegou inteiro ao servidor. Tente de novo; se o arquivo "
                        + "estiver na nuvem (Drive, WhatsApp), baixe-o para o aparelho antes de enviar."));
        problem.setProperty("code", "upload_incomplete");
        return ResponseEntity.badRequest().body(problem);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> Map.of(
                        "field", error.getField(),
                        "message", message(String.valueOf(error.getDefaultMessage()),
                                String.valueOf(error.getDefaultMessage()))))
                .toList();

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                message("validation_failed", "Dados inválidos."));
        problem.setProperty("code", "validation_failed");
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }
}
