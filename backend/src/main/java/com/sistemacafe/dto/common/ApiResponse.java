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

    public static <T> ApiResponse<T> ok(String message, T data) {
        return of(HttpStatus.OK, message, data, null);
    }

    public static <T> ApiResponse<T> ok(String message, T data, Map<String, Object> meta) {
        return of(HttpStatus.OK, message, data, meta);
    }

    public static <T> ApiResponse<T> created(String message, T data) {
        return of(HttpStatus.CREATED, message, data, null);
    }

    public static <T> ApiResponse<PagedResponse<T>> fromPage(String message, Page<T> page) {
        PagedResponse<T> paged = PagedResponse.from(page);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("page", paged.getPage());
        meta.put("size", paged.getSize());
        meta.put("totalElements", paged.getTotalElements());
        meta.put("totalPages", paged.getTotalPages());
        return of(HttpStatus.OK, message, paged, meta);
    }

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
