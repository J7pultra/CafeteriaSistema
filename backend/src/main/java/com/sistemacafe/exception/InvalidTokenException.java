package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando un token JWT de acceso o refresco es inválido, expirado o
 * manipulado.
 */
@Getter
public class InvalidTokenException extends RuntimeException {

    /** Código estándar para tokens de acceso o refresco rechazados. */
    private final String errorCode = "INVALID_TOKEN";

    /** Construye la excepción con el motivo del rechazo del token. */
    public InvalidTokenException(String message) {
        super(message);
    }

    /** Construye la excepción propagando el error criptográfico subyacente. */
    public InvalidTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
