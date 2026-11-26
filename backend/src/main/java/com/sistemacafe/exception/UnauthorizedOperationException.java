package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando una operación requiere autenticación válida o el usuario no
 * está autorizado para realizarla.
 */
@Getter
public class UnauthorizedOperationException extends RuntimeException {

    private final String errorCode = "UNAUTHORIZED_OPERATION";

    public UnauthorizedOperationException(String message) {
        super(message);
    }
}
