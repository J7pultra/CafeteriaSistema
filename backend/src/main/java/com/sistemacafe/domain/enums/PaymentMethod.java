// ============================================================================
// Rol arquitectónico: Enumeración de dominio para los métodos de pago admitidos
// en órdenes registradas y checkout de visitantes, con deserialización tolerante
// a variantes en español e inglés.
// ============================================================================
package com.sistemacafe.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Métodos de pago soportados al crear órdenes o ejecutar checkout de invitado.
 * <p>
 * Se persiste como cadena legible en {@code orders.payment_method} y admite
 * sinónimos en español (útil para entradas conversacionales del asistente IA).
 */
public enum PaymentMethod {
    CREDIT_CARD,
    DEBIT_CARD,
    CASH,
    BANK_TRANSFER,
    LOYALTY_POINTS;

    /**
     * Convierte una cadena de entrada en el {@link PaymentMethod} correspondiente.
     * <p>
     * Acepta etiquetas en español ({@code TARJETA_CREDITO}, {@code EFECTIVO}, etc.)
     * e inglés sin sensibilidad a mayúsculas. Ante valor nulo o no reconocido,
     * retorna {@link #CREDIT_CARD} como valor por defecto.
     *
     * @param value texto del método de pago recibido en JSON
     * @return constante de {@link PaymentMethod} resuelta
     */
    @JsonCreator
    public static PaymentMethod fromString(String value) {
        if (value == null) return CREDIT_CARD;
        String normalized = value.trim().toUpperCase();
        switch (normalized) {
            case "TARJETA_CREDITO":
            case "CREDIT_CARD":
                return CREDIT_CARD;
            case "TARJETA_DEBITO":
            case "DEBIT_CARD":
                return DEBIT_CARD;
            case "EFECTIVO":
            case "CASH":
                return CASH;
            case "TRANSFERENCIA":
            case "BANK_TRANSFER":
                return BANK_TRANSFER;
            case "PUNTOS_LEALTAD":
            case "LOYALTY_POINTS":
                return LOYALTY_POINTS;
            default:
                for (PaymentMethod pm : values()) {
                    if (pm.name().equalsIgnoreCase(normalized)) {
                        return pm;
                    }
                }
                return CREDIT_CARD;
        }
    }
}
