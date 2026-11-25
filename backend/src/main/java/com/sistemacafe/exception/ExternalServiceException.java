package com.sistemacafe.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Se lanza ante fallos de conectividad o respuesta de servicios externos
 * (Redis, proveedores externos).
 */
@Getter
public class ExternalServiceException extends RuntimeException {

    private final String errorCode = "EXTERNAL_SERVICE_UNAVAILABLE";
    private final HttpStatus status;

    public ExternalServiceException(String message) {
        this(message, HttpStatus.SERVICE_UNAVAILABLE, null);
    }

    public ExternalServiceException(String message, HttpStatus status, Throwable cause) {
        super(message, cause);
        this.status = status != null ? status : HttpStatus.SERVICE_UNAVAILABLE;
    }
}
