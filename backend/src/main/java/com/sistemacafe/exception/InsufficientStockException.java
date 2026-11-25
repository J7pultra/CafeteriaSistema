package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando la cantidad solicitada de un producto supera las existencias
 * disponibles.
 */
@Getter
public class InsufficientStockException extends BusinessRuleException {

    private final String errorCode = "INSUFFICIENT_STOCK";

    public InsufficientStockException(String productName, int available, int requested) {
        super(String.format(
                "Stock insuficiente para '%s'. Disponible: %d unidad(es), solicitado: %d unidad(es).",
                productName, available, requested));
    }

    public InsufficientStockException(String message) {
        super(message);
    }
}
