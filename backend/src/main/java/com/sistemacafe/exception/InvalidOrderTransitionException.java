package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando se intenta aplicar una transición de estado no permitida en
 * el ciclo de vida de una orden.
 */
@Getter
public class InvalidOrderTransitionException extends BusinessRuleException {

    /** Código semántico de error para transiciones de estado prohibidas. */
    private final String errorCode = "INVALID_ORDER_STATE_TRANSITION";

    /** Construye la excepción indicando la transición inválida detectada. */
    public InvalidOrderTransitionException(String message) {
        super(message);
    }
}
