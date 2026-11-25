package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando se intenta registrar una entidad con un identificador único
 * ya existente (SKU, correo, usuario).
 */
@Getter
public class DuplicateResourceException extends BusinessRuleException {

    private final String errorCode = "DUPLICATE_RESOURCE";

    public DuplicateResourceException(String message) {
        super(message);
    }
}
