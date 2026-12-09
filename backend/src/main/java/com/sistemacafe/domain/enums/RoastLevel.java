// ============================================================================
// Rol arquitectónico: Enumeración de dominio para niveles de tueste de grano
// de especialidad, conservada para interoperabilidad de contratos históricos y
// normalización bilingüe de atributos de café.
// ============================================================================
package com.sistemacafe.domain.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * Grados de tueste disponibles para granos y mezclas de café de especialidad.
 * <p>
 * Proporciona deserialización tolerante a sinónimos en español e inglés mediante Jackson.
 */
public enum RoastLevel {
    LIGHT,
    MEDIUM_LIGHT,
    MEDIUM,
    MEDIUM_DARK,
    DARK;

    /**
     * Resuelve el nivel de tueste a partir de una etiqueta textual en español o inglés.
     * <p>
     * Si el valor es nulo, vacío o no corresponde a ninguna constante ni alias reconocido,
     * devuelve {@link #MEDIUM} como nivel equilibrado por defecto.
     *
     * @param value nombre o sinónimo del nivel de tueste
     * @return constante de {@link RoastLevel} correspondiente
     */
    @JsonCreator
    public static RoastLevel fromString(String value) {
        if (value == null || value.isBlank()) {
            return MEDIUM;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace(" ", "_").replace("Í", "I");

        return switch (normalized) {
            case "CLARO", "LIGHT", "RUBIO" -> LIGHT;
            case "MEDIO_CLARO", "MEDIUM_LIGHT" -> MEDIUM_LIGHT;
            case "MEDIO", "MEDIUM" -> MEDIUM;
            case "MEDIO_OSCURO", "MEDIUM_DARK" -> MEDIUM_DARK;
            case "OSCURO", "DARK", "ESPRESSO", "ITALIANO", "FRANCES" -> DARK;
            default -> {
                try {
                    yield RoastLevel.valueOf(normalized);
                } catch (IllegalArgumentException e) {
                    yield MEDIUM;
                }
            }
        };
    }

    /**
     * Serializa el nivel de tueste utilizando el nombre exacto de la constante enum.
     *
     * @return identificador textual del nivel de tueste
     */
    @JsonValue
    public String toValue() {
        return this.name();
    }
}
