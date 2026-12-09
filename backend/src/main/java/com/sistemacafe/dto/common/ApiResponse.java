package com.sistemacafe.dto.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Envoltura estandarizada para todas las respuestas HTTP exitosas de la API
 * REST.
 *
 * @param <T> Tipo del payload encapsulado en {@code data}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    @Builder.Default
    private boolean success = true;

    private int status;

    private String message;

    private T data;

    private Map<String, Object> meta;

    private String traceId;

    @Builder.Default
    private Instant timestamp = Instant.now();

    /**
     * Resuelve el identificador de traza desde SLF4J MDC o genera uno corto si no
     * existe contexto activo.
     */
    public static String resolveTraceId() {
        String mdcTrace = MDC.get("traceId");
        if (mdcTrace != null && !mdcTrace.isBlank()) {
            return mdcTrace;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /**
     * Construye una respuesta HTTP 200 OK sin metadatos adicionales.
     *
     * @param message mensaje descriptivo del resultado.
     * @param data    carga útil serializable de respuesta.
     * @return envoltura estándar {@link ApiResponse}.
     */
    public static <T> ApiResponse<T> ok(String message, T data) {
        return of(HttpStatus.OK, message, data, null);
    }

    /**
     * Construye una respuesta HTTP 200 OK incluyendo metadatos auxiliares (ej. paginación).
     *
     * @param message mensaje descriptivo del resultado.
     * @param data    carga útil serializable de respuesta.
     * @param meta    mapa clave-valor de metadatos complementarios.
     * @return envoltura estándar {@link ApiResponse}.
     */
    public static <T> ApiResponse<T> ok(String message, T data, Map<String, Object> meta) {
        return of(HttpStatus.OK, message, data, meta);
    }

    /**
     * Construye una respuesta HTTP 201 Created tras la creación de un recurso.
     *
     * @param message mensaje de confirmación.
     * @param data    recurso creado.
     * @return envoltura estándar {@link ApiResponse}.
     */
    public static <T> ApiResponse<T> created(String message, T data) {
        return of(HttpStatus.CREATED, message, data, null);
    }

    /**
     * Envuelve una página de Spring Data en {@link PagedResponse} e inyecta metadatos de paginación.
     *
     * @param message mensaje descriptivo de la consulta.
     * @param page    resultado paginado de Spring Data.
     * @return respuesta paginada con metadatos {@code page}, {@code size}, {@code totalElements} y {@code totalPages}.
     */
    public static <T> ApiResponse<PagedResponse<T>> fromPage(String message, Page<T> page) {
        PagedResponse<T> paged = PagedResponse.from(page);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("page", paged.getPage());
        meta.put("size", paged.getSize());
        meta.put("totalElements", paged.getTotalElements());
        meta.put("totalPages", paged.getTotalPages());
        return of(HttpStatus.OK, message, paged, meta);
    }

    /**
     * Método fábrica genérico para construir respuestas con cualquier código de estado HTTP.
     *
     * @param httpStatus código HTTP resultante.
     * @param message    mensaje legible para cliente/auditoría.
     * @param data       cuerpo de respuesta.
     * @param meta       metadatos opcionales.
     * @return instancia construida con {@code traceId} y marca temporal UTC.
     */
    public static <T> ApiResponse<T> of(HttpStatus httpStatus, String message, T data, Map<String, Object> meta) {
        return ApiResponse.<T>builder()
                .success(httpStatus.is2xxSuccessful())
                .status(httpStatus.value())
                .message(message)
                .data(data)
                .meta(meta)
                .traceId(resolveTraceId())
                .timestamp(Instant.now())
                .build();
    }
}
