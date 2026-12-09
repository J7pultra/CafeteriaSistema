package com.sistemacafe.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.Map;

/**
 * Contrato estándar de error HTTP retornado por la API ante fallos de validación, negocio o infraestructura.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ErrorResponse {

    /** Indica explícitamente que la petición falló ({@code false}). */
    @Builder.Default
    private boolean success = false;

    /** Código numérico de estado HTTP resultante. */
    private int status;

    /** Razón textual estándar asociada al estado HTTP. */
    private String error;

    /** Código semántico interno del error (ej. {@code VALIDATION_ERROR}, {@code INSUFFICIENT_STOCK}). */
    private String errorCode;

    /** Descripción legible para el usuario o cliente consumidor. */
    private String message;

    /** Ruta URI donde ocurrió la excepción. */
    private String path;

    /** Detalle campo por campo en errores de validación o parámetros faltantes. */
    private Map<String, String> details;

    /** Identificador de correlación SLF4J/MDC para rastrear el incidente en logs y auditoría. */
    private String traceId;

    /** Marca temporal UTC en que se generó la respuesta de error. */
    @Builder.Default
    private Instant timestamp = Instant.now();
}
