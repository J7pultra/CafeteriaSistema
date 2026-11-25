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

    @Builder.Default
    private boolean success = false;

    private int status;

    private String error;

    private String errorCode;

    private String message;

    private String path;

    private Map<String, String> details;

    private String traceId;

    @Builder.Default
    private Instant timestamp = Instant.now();
}
