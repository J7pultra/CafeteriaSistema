package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando una operación requiere autenticación válida o el usuario no
 * está autorizado para realizarla.
 */
@Getter
public class UnauthorizedOperationException extends RuntimeException {

    /** Código semántico retornado cuando falta sesión válida o titularidad sobre el recurso. */
    private final String errorCode = "UNAUTHORIZED_OPERATION";

    /** Crea la excepción con la descripción del bloqueo de seguridad. */
    public UnauthorizedOperationException(String message) {
        super(message);
    }
}
