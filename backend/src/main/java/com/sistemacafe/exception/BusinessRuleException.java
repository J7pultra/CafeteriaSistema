package com.sistemacafe.exception;

/**
 * Excepción base de dominio lanzada cuando una operación infringe una regla de negocio
 * (mapeada a HTTP 422 Unprocessable Entity en {@link GlobalExceptionHandler}).
 */
public class BusinessRuleException extends RuntimeException {

    /** Crea una excepción de regla de negocio con mensaje descriptivo para el cliente. */
    public BusinessRuleException(String message) {
        super(message);
    }

    /** Crea una excepción de regla de negocio preservando la causa original. */
    public BusinessRuleException(String message, Throwable cause) {
        super(message, cause);
    }
}
