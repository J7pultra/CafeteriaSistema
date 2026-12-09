// ============================================================================
// Rol arquitectónico: Enumeración de dominio que modela la máquina de estados
// de una orden (`PENDIENTE -> CONFIRMADO -> EN_PREPARACION -> LISTO -> ENTREGADO`
// o `CANCELADO`), con normalización Jackson bilingüe para retrocompatibilidad.
// ============================================================================
package com.sistemacafe.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * Estados posibles en el ciclo de vida operativo de una orden de cafetería.
 * <p>
 * Incluye constantes canónicas en español para la operación actual y alias históricos
 * en inglés para mantener compatibilidad con registros existentes y clientes externos.
 * Las transiciones válidas se validan en la capa de servicio ({@code OrderServiceImpl}).
 */
public enum OrderStatus {
    PENDIENTE,
    CONFIRMADO,
    EN_PREPARACION,
    LISTO,
    ENTREGADO,
    CANCELADO,

    // Aliases para compatibilidad histórica
    PENDING,
    CONFIRMED,
    PREPARING,
    READY_FOR_PICKUP,
    IN_DELIVERY,
    DELIVERED,
    CANCELLED;

    /**
     * Deserializa un texto entrante hacia la constante {@link OrderStatus} canónica correspondiente.
     * <p>
     * Normaliza espacios, tildes y mayúsculas, aceptando sinónimos en español e inglés.
     * Si el valor es nulo, vacío o desconocido, retorna {@link #PENDIENTE} como estado seguro.
     *
     * @param value representación textual recibida en el payload JSON o parámetro HTTP
     * @return estado canónico equivalente o {@link #PENDIENTE} por defecto
     */
    @JsonCreator
    public static OrderStatus fromString(String value) {
        if (value == null || value.isBlank()) {
            return PENDIENTE;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT)
                .replace(" ", "_")
                .replace("Ó", "O");

        return switch (normalized) {
            case "PENDIENTE", "PENDING" -> PENDIENTE;
            case "CONFIRMADO", "CONFIRMED" -> CONFIRMADO;
            case "EN_PREPARACION", "EN_PREPARACIÓN", "PREPARING", "PREPARACION" -> EN_PREPARACION;
            case "LISTO", "READY", "READY_FOR_PICKUP" -> LISTO;
            case "ENTREGADO", "DELIVERED", "IN_DELIVERY" -> ENTREGADO;
            case "CANCELADO", "CANCELLED", "CANCELED" -> CANCELADO;
            default -> {
                try {
                    yield OrderStatus.valueOf(normalized);
                } catch (IllegalArgumentException e) {
                    yield PENDIENTE;
                }
            }
        };
    }

    /**
     * Serializa el estado hacia su etiqueta canónica en español para la API REST.
     * <p>
     * Consolida cualquier alias histórico en inglés a su estado equivalente vigente.
     *
     * @return nombre canónico del estado de orden en español
     */
    @JsonValue
    public String toValue() {
        return switch (this) {
            case PENDING, PENDIENTE -> "PENDIENTE";
            case CONFIRMED, CONFIRMADO -> "CONFIRMADO";
            case PREPARING, EN_PREPARACION -> "EN_PREPARACION";
            case READY_FOR_PICKUP, LISTO -> "LISTO";
            case IN_DELIVERY, DELIVERED, ENTREGADO -> "ENTREGADO";
            case CANCELLED, CANCELADO -> "CANCELADO";
        };
    }
}
