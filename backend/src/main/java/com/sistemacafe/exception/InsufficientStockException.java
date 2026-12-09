package com.sistemacafe.exception;

import lombok.Getter;

/**
 * Se lanza cuando la cantidad solicitada de un producto supera las existencias
 * disponibles.
 */
@Getter
public class InsufficientStockException extends BusinessRuleException {

    /** Código de error estructurado retornado por el manejador global. */
    private final String errorCode = "INSUFFICIENT_STOCK";

    /** Construye el mensaje detallando producto, stock disponible y cantidad solicitada. */
    public InsufficientStockException(String productName, int available, int requested) {
        super(String.format(
                "Stock insuficiente para '%s'. Disponible: %d unidad(es), solicitado: %d unidad(es).",
                productName, available, requested));
    }

    /** Constructor con mensaje personalizado para reglas de stock específicas. */
    public InsufficientStockException(String message) {
        super(message);
    }
}
