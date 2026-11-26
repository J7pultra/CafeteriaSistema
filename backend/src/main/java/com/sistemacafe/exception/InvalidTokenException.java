package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando un token JWT de acceso o refresco es inválido, expirado o
 * manipulado.
 */
@Getter
public class InvalidTokenException extends RuntimeException {

    private final String errorCode = "INVALID_TOKEN";

    public InvalidTokenException(String message) {
        super(message);
    }

    public InvalidTokenException(String message, Throwable cause) {
        super(message, cause);
    }
}
