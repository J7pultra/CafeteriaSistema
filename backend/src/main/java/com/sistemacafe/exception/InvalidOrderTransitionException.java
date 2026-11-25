package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando se intenta aplicar una transición de estado no permitida en
 * el ciclo de vida de una orden.
 */
@Getter
public class InvalidOrderTransitionException extends BusinessRuleException {

    private final String errorCode = "INVALID_ORDER_STATE_TRANSITION";

    public InvalidOrderTransitionException(String message) {
        super(message);
    }
}
