package com.booksmith.common.error;

import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * Erro de negócio convertido em resposta RFC 9457 (application/problem+json)
 * pelo {@link GlobalExceptionHandler}. O {@code code} é estável e pode ser usado pelo frontend.
 */
@Getter
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> properties;
    /** Os valores da mensagem traduzida ({@code {0}}, {@code {1}}… em {@code i18n/problems_en.properties}). */
    private transient Object[] args = new Object[0];
    /** A chave da tradução; sem ela, o próprio código. */
    private String messageKey;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public ApiException(HttpStatus status, String code, String message, Map<String, Object> properties) {
        super(message);
        this.status = status;
        this.code = code;
        this.properties = properties;
    }

    /**
     * Guarda a exceção original como causa: aparece no log (para achar onde o erro começou), nunca na resposta ao
     * cliente, que só vê o {@code code} e a mensagem.
     */
    public ApiException causedBy(Throwable cause) {
        initCause(cause);
        return this;
    }

    /**
     * Os valores que a mensagem em outro idioma usa (ex.: o limite em "até {0} caracteres"); a mensagem em português
     * já vem com eles no texto.
     */
    public ApiException withArgs(Object... values) {
        this.args = values.clone();
        return this;
    }

    /**
     * A chave da tradução quando o mesmo código tem mensagens diferentes (ex.: {@code unauthorized} para senha errada
     * e para login com Google vencido). O código da resposta não muda.
     */
    public ApiException withMessageKey(String key) {
        this.messageKey = key;
        return this;
    }

    public String getMessageKey() {
        return messageKey == null ? code : messageKey;
    }

    public Object[] getArgs() {
        return args.clone();
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", message);
    }

    public static ApiException conflict(String code, String message, Map<String, Object> properties) {
        return new ApiException(HttpStatus.CONFLICT, code, message, properties);
    }

    public static ApiException unprocessable(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }
}
