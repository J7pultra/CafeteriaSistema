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

    public GlobalExceptionHandler() {
        this.auditLogServiceProvider = null;
        this.metadataResolverProvider = null;
    }

    @Autowired
    public GlobalExceptionHandler(
            ObjectProvider<AuditLogService> auditLogServiceProvider,
            ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider) {
        this.auditLogServiceProvider = auditLogServiceProvider;
        this.metadataResolverProvider = metadataResolverProvider;
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFoundException(
            ResourceNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", ex.getMessage(), request, null);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ErrorResponse> handleDuplicateResourceException(
            DuplicateResourceException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(InsufficientStockException.class)
    public ResponseEntity<ErrorResponse> handleInsufficientStockException(
            InsufficientStockException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(InvalidOrderTransitionException.class)
    public ResponseEntity<ErrorResponse> handleInvalidOrderTransitionException(
            InvalidOrderTransitionException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ErrorResponse> handleBusinessRuleException(
            BusinessRuleException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, "BUSINESS_RULE_VIOLATION", ex.getMessage(), request, null);
    }

    @ExceptionHandler(UnauthorizedOperationException.class)
    public ResponseEntity<ErrorResponse> handleUnauthorizedOperationException(
            UnauthorizedOperationException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ErrorResponse> handleInvalidTokenException(
            InvalidTokenException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(ExpiredJwtException.class)
    public ResponseEntity<ErrorResponse> handleExpiredJwtException(
            ExpiredJwtException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED",
                "El token de sesión ha expirado. Por favor, inicia sesión nuevamente.", request, null);
    }

    @ExceptionHandler(JwtException.class)
    public ResponseEntity<ErrorResponse> handleJwtException(
            JwtException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "INVALID_JWT",
                "El token de autenticación proporcionado no es válido o fue alterado.", request, null);
    }

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ErrorResponse> handleExternalServiceException(
            ExternalServiceException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.error("[traceId={}] Fallo de servicio externo en {}: {}", traceId, request.getRequestURI(), ex.getMessage(), ex);
        return buildWithTrace(ex.getStatus(), ex.getErrorCode(), ex.getMessage(), request, null, traceId);
    }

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

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParam(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        Map<String, String> details = Map.of(ex.getParameterName(), "Parámetro requerido faltante");
        return build(HttpStatus.BAD_REQUEST, "MISSING_PARAMETER",
                "Falta el parámetro obligatorio '" + ex.getParameterName() + "'.", request, details);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        Map<String, String> details = Map.of(ex.getName(), "Tipo de dato inválido en parámetro");
        return build(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER_TYPE",
                "El parámetro '" + ex.getName() + "' tiene un formato inválido.", request, details);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "El método HTTP '" + ex.getMethod() + "' no está soportado en esta ruta.", request, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            NoResourceFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "ENDPOINT_NOT_FOUND",
                "El recurso o endpoint solicitado no existe.", request, null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.warn("[traceId={}] Violación de integridad en {}: {}", traceId, request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return buildWithTrace(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION",
                "La operación infringe una restricción de unicidad o integridad referencial.", request, null, traceId);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLockingFailure(
            OptimisticLockingFailureException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.warn("[traceId={}] Conflicto de concurrencia optimista en {}", traceId, request.getRequestURI());
        return buildWithTrace(HttpStatus.CONFLICT, "OPTIMISTIC_LOCK_CONFLICT",
                "El registro fue modificado concurrentemente por otro usuario. Recarga e intenta de nuevo.",
                request, null, traceId);
    }

    @ExceptionHandler({ IllegalArgumentException.class, IllegalStateException.class })
    public ResponseEntity<ErrorResponse> handleIllegalStateAndArgumentException(
            RuntimeException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", ex.getMessage(), request, null);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ErrorResponse> handleBadCredentialsException(
            BadCredentialsException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", ex.getMessage(), request, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDeniedException(
            AccessDeniedException ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        recordAccessDeniedAudit(request, traceId);
        return buildWithTrace(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                "Acceso denegado: No posee los permisos necesarios para ejecutar esta acción.",
                request, null, traceId);
    }

    private void recordAccessDeniedAudit(HttpServletRequest request, String traceId) {
        if (auditLogServiceProvider == null) {
            return;
        }
        try {
            AuditLogService auditLogService = auditLogServiceProvider.getIfAvailable();
            if (auditLogService == null) {
                return;
            }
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

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadableException(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_JSON",
                "Formato de datos JSON inválido o valor de campo no reconocido.", request, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGlobalException(Exception ex, HttpServletRequest request) {
        String traceId = ApiResponse.resolveTraceId();
        log.error("[traceId={}] Error interno no controlado en {} {}: {}",
                traceId, request.getMethod(), request.getRequestURI(), ex.getMessage(), ex);
        return buildWithTrace(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR",
                "Ocurrió un error interno inesperado en el servidor. Código de seguimiento: " + traceId,
                request, null, traceId);
    }

    private ResponseEntity<ErrorResponse> build(
            HttpStatus status,
            String errorCode,
            String message,
            HttpServletRequest request,
            Map<String, String> details) {
        return buildWithTrace(status, errorCode, message, request, details, ApiResponse.resolveTraceId());
    }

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
