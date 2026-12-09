package com.sistemacafe.exception;

import com.sistemacafe.audit.AuditEventCommand;
import com.sistemacafe.audit.AuditRequestMetadataResolver;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.service.AuditLogService;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Manejador global centralizado de excepciones HTTP para garantizar respuestas uniformes y trazables.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private final ObjectProvider<AuditLogService> auditLogServiceProvider;
    private final ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider;

    /** Constructor por defecto empleado cuando los beans opcionales de auditoría no están presentes. */
    public GlobalExceptionHandler() {
        this.auditLogServiceProvider = null;
        this.metadataResolverProvider = null;
    }

    /**
     * Constructor inyectado con proveedores opcionales para registrar eventos {@code ACCESS_DENIED} en auditoría.
     *
     * @param auditLogServiceProvider  proveedor diferido del servicio de auditoría.
     * @param metadataResolverProvider extractor de IP, método, ruta y User-Agent HTTP.
     */
    @Autowired
    public GlobalExceptionHandler(
            ObjectProvider<AuditLogService> auditLogServiceProvider,
            ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider) {
        this.auditLogServiceProvider = auditLogServiceProvider;
        this.metadataResolverProvider = metadataResolverProvider;
    }

    /** Mapea recursos inexistentes a HTTP 404 ({@code RESOURCE_NOT_FOUND}). */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFoundException(
            ResourceNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", ex.getMessage(), request, null);
    }

    /** Mapea conflictos de unicidad a HTTP 409 ({@code DuplicateResourceException}). */
    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ErrorResponse> handleDuplicateResourceException(
            DuplicateResourceException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    /** Mapea falta de inventario suficiente a HTTP 422 Unprocessable Entity. */
    @ExceptionHandler(InsufficientStockException.class)
    public ResponseEntity<ErrorResponse> handleInsufficientStockException(
            InsufficientStockException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    /** Mapea transiciones inválidas en el ciclo de vida de un pedido a HTTP 422. */
    @ExceptionHandler(InvalidOrderTransitionException.class)
    public ResponseEntity<ErrorResponse> handleInvalidOrderTransitionException(
            InvalidOrderTransitionException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    /** Mapea violaciones generales de reglas de negocio a HTTP 422. */
    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ErrorResponse> handleBusinessRuleException(
            BusinessRuleException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, "BUSINESS_RULE_VIOLATION", ex.getMessage(), request, null);
    }

    /** Mapea operaciones sin autorización de negocio a HTTP 401. */
    @ExceptionHandler(UnauthorizedOperationException.class)
    public ResponseEntity<ErrorResponse> handleUnauthorizedOperationException(
            UnauthorizedOperationException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    /** Mapea tokens de refresco o sesión inválidos a HTTP 401. */
    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ErrorResponse> handleInvalidTokenException(
            InvalidTokenException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    /** Mapea JWT expirados a HTTP 401 ({@code TOKEN_EXPIRED}). */
    @ExceptionHandler(ExpiredJwtException.class)
    public ResponseEntity<ErrorResponse> handleExpiredJwtException(
            ExpiredJwtException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED",
                "El token de sesión ha expirado. Por favor, inicia sesión nuevamente.", request, null);
    }

    /** Mapea errores de firma o formato JWT a HTTP 401 ({@code INVALID_JWT}). */
    @ExceptionHandler(JwtException.class)
    public ResponseEntity<ErrorResponse> handleJwtException(
            JwtException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "INVALID_JWT",
                "El token de autenticación proporcionado no es válido o fue alterado.", request, null);
    }

    /** Registra fallos de comunicación con servicios externos y devuelve el estado propagado. */
    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ErrorResponse> handleExternalServiceException(
            ExternalServiceException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.error("[traceId={}] Fallo de servicio externo en {}: {}", traceId, request.getRequestURI(), ex.getMessage(), ex);
        return buildWithTrace(ex.getStatus(), ex.getErrorCode(), ex.getMessage(), request, null, traceId);
    }

    /** Agrupa errores de Bean Validation (`@Valid`) por campo y responde HTTP 400 ({@code VALIDATION_ERROR}). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationExceptions(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> details = new LinkedHashMap<>();
        ex.getBindingResult().getAllErrors().forEach(error -> {
            String fieldName = error instanceof FieldError fe ? fe.getField() : error.getObjectName();
            details.put(fieldName, error.getDefaultMessage());
        });
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                "Error de validación en los campos de la petición", request, details);
    }

    /** Mapea query params obligatorios ausentes a HTTP 400 ({@code MISSING_PARAMETER}). */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParam(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        Map<String, String> details = Map.of(ex.getParameterName(), "Parámetro requerido faltante");
        return build(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER",
                "Falta el parámetro obligatorio '" + ex.getParameterName() + "'.", request, details);
    }

    /** Mapea tipos incompatibles en path variables o parámetros a HTTP 400. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        Map<String, String> details = Map.of(ex.getName(), "Tipo de dato inválido en parámetro");
        return build(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER_TYPE",
                "El parámetro '" + ex.getName() + "' tiene un formato inválido.", request, details);
    }

    /** Mapea verbos HTTP no permitidos en una ruta a HTTP 405. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "El método HTTP '" + ex.getMethod() + "' no está soportado en esta ruta.", request, null);
    }

    /** Mapea rutas o recursos estáticos inexistentes a HTTP 404 ({@code ENDPOINT_NOT_FOUND}). */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            NoResourceFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "ENDPOINT_NOT_FOUND",
                "El recurso o endpoint solicitado no existe.", request, null);
    }

    /** Traduce violaciones SQL de claves únicas o foráneas a HTTP 409 ({@code DATA_INTEGRITY_VIOLATION}). */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.warn("[traceId={}] Violación de integridad en {}: {}", traceId, request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return buildWithTrace(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION",
                "La operación infringe una restricción de unicidad o integridad referencial.", request, null, traceId);
    }

    /** Traduce conflictos de versión optimista (`@Version`) en escritura concurrente a HTTP 409. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLockingFailure(
            OptimisticLockingFailureException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.warn("[traceId={}] Conflicto de concurrencia optimista en {}", traceId, request.getRequestURI());
        return buildWithTrace(HttpStatus.CONFLICT, "OPTIMISTIC_LOCK_CONFLICT",
                "El registro fue modificado concurrentemente por otro usuario. Recarga e intenta de nuevo.",
                request, null, traceId);
    }

    /** Mapea argumentos o estados inválidos lanzados desde servicios a HTTP 400 ({@code INVALID_REQUEST}). */
    @ExceptionHandler({ IllegalArgumentException.class, IllegalStateException.class })
    public ResponseEntity<ErrorResponse> handleIllegalStateAndArgumentException(
            RuntimeException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", ex.getMessage(), request, null);
    }

    /** Mapea fallos de autenticación por usuario o contraseña incorrectos a HTTP 401. */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ErrorResponse> handleBadCredentialsException(
            BadCredentialsException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", ex.getMessage(), request, null);
    }

    /**
     * Mapea rechazos de autorización RBAC/PBAC (`AccessDeniedException`) a HTTP 403
     * registrando previamente el intento en el log de auditoría.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDeniedException(
            AccessDeniedException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        // Registrar evento ACCESS_DENIED antes de devolver 403 para trazabilidad de seguridad
        recordAccessDeniedAudit(request, traceId);
        return buildWithTrace(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                "Acceso denegado: No posee los permisos necesarios para ejecutar esta acción.",
                request, null, traceId);
    }

    /**
     * Persiste de forma segura un evento {@link AuditActionType#ACCESS_DENIED} cuando falla un control PBAC,
     * evitando que errores de auditoría oculten el HTTP 403 original.
     */
    private void recordAccessDeniedAudit(HttpServletRequest request, String traceId) {
        if (auditLogServiceProvider == null) {
            return;
        }
        try {
            AuditLogService auditLogService = auditLogServiceProvider.getIfAvailable();
            if (auditLogService == null) {
                return;
            }
            // Extraer IP, User-Agent y endpoint real desde el resolver HTTP si está disponible
            AuditRequestMetadataResolver resolver = metadataResolverProvider != null
                    ? metadataResolverProvider.getIfAvailable()
                    : null;
            AuditRequestMetadataResolver.RequestMetadata reqMeta = resolver != null
                    ? resolver.extractFromRequest(request)
                    : new AuditRequestMetadataResolver.RequestMetadata(
                            request.getRemoteAddr(), request.getHeader("User-Agent"), request.getMethod(), request.getRequestURI());

            auditLogService.recordEvent(AuditEventCommand.builder()
                    .actionType(AuditActionType.ACCESS_DENIED)
                    .entityName("Authorization")
                    .newState(Map.of("path", request.getRequestURI(), "method", request.getMethod()))
                    .ipAddress(reqMeta.ipAddress())
                    .userAgent(reqMeta.userAgent())
                    .httpMethod(reqMeta.httpMethod())
                    .endpoint(reqMeta.endpoint())
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .traceId(traceId)
                    .details("Acceso denegado por falta de permisos (PBAC)")
                    .build());
        } catch (Exception auditEx) {
            log.warn("No se pudo registrar ACCESS_DENIED en auditoría: {}", auditEx.getMessage());
        }
    }

    /** Mapea cuerpos JSON mal formados o enums desconocidos a HTTP 400 ({@code MALFORMED_JSON}). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadableException(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_JSON",
                "Formato de datos JSON inválido o valor de campo no reconocido.", request, null);
    }

    /** Captura cualquier excepción no controlada restante y devuelve HTTP 500 con {@code traceId} de soporte. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGlobalException(Exception ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.error("[traceId={}] Error interno no controlado en {} {}: {}",
                traceId, request.getMethod(), request.getRequestURI(), ex.getMessage(), ex);
        return buildWithTrace(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR",
                "Ocurrió un error interno inesperado en el servidor. Código de seguimiento: " + traceId,
                request, null, traceId);
    }

    /** Atajo interno para construir un {@link ErrorResponse} resolviendo automáticamente el {@code traceId}. */
    private ResponseEntity<ErrorResponse> build(
            HttpStatus status,
            String errorCode,
            String message,
            HttpServletRequest request,
            Map<String, String> details) {
        return buildWithTrace(status, errorCode, message, request, details, ApiResponse.resolveTraceId());
    }

    /** Ensambla la respuesta uniforme {@link ErrorResponse} incluyendo marca temporal UTC y código de traza. */
    private ResponseEntity<ErrorResponse> buildWithTrace(
            HttpStatus status,
            String errorCode,
            String message,
            HttpServletRequest request,
            Map<String, String> details,
            String traceId) {
        ErrorResponse body = ErrorResponse.builder()
                .success(false)
                .status(status.value())
                .error(status.getReasonPhrase())
                .errorCode(errorCode)
                .message(message)
                .path(request.getRequestURI())
                .details(details)
                .traceId(traceId)
                .timestamp(Instant.now())
                .build();
        return new ResponseEntity<>(body, status);
    }
}
