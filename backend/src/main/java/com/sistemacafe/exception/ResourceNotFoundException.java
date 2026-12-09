package com.sistemacafe.exception;

/**
 * Excepción de dominio lanzada cuando una entidad solicitada no existe en la base de datos
 * (mapeada a HTTP 404 Not Found).
 */
public class ResourceNotFoundException extends RuntimeException {

    /** Crea la excepción con un mensaje personalizado. */
    public ResourceNotFoundException(String message) {
        super(message);
    }

    /** Crea un mensaje uniforme indicando entidad, campo buscado y valor consultado. */
    public ResourceNotFoundException(String resourceName, String fieldName, Object fieldValue) {
        super(String.format("%s no encontrado con %s: '%s'", resourceName, fieldName, fieldValue));
    }
}
