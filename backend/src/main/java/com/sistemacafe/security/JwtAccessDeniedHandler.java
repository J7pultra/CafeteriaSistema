package com.sistemacafe.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sistemacafe.audit.AuditEventCommand;
import com.sistemacafe.audit.AuditRequestMetadataResolver;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.exception.ErrorResponse;
import com.sistemacafe.service.AuditLogService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

/**
 * Manejador de autorizaciones denegadas ({@link AccessDeniedHandler}) que intercepta errores
 * HTTP 403 Forbidden emitidos por Spring Security cuando un usuario autenticado carece del
 * permiso PBAC o rol requerido para un endpoint.
 *
 * <p>Además de responder un cuerpo JSON uniforme con {@link ErrorResponse} y {@code traceId}
 * correlacionado, registra el evento {@link AuditActionType#ACCESS_DENIED} en auditoría usando
 * {@link ObjectProvider} de carga perezosa para evitar ciclos de dependencias en el arranque
 * de la cadena de filtros de seguridad.
 */
@Slf4j
@Component
public class JwtAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;
    private final ObjectProvider<AuditLogService> auditLogServiceProvider;
    private final ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider;

    /**
     * Constructor sin argumentos orientado a pruebas unitarias aisladas sin contenedor Spring.
     */
    public JwtAccessDeniedHandler() {
        this(null, null);
    }

    /**
     * Construye el manejador inyectando proveedores diferidos para el subsistema de auditoría
     * e inicializando un {@link ObjectMapper} con formato temporal ISO-8601.
     *
     * @param auditLogServiceProvider proveedor diferido del servicio de auditoría
     * @param metadataResolverProvider proveedor diferido para extraer IP, método y endpoint de la petición
     */
    @Autowired
    public JwtAccessDeniedHandler(
            ObjectProvider<AuditLogService> auditLogServiceProvider,
            ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider) {
        this.auditLogServiceProvider = auditLogServiceProvider;
        this.metadataResolverProvider = metadataResolverProvider;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * Procesa el rechazo de autorización escribiendo la auditoría de seguridad correspondiente
     * y serializando una respuesta JSON HTTP 403 con código {@code ACCESS_DENIED}.
     *
     * @param request petición HTTP rechazada
     * @param response respuesta HTTP donde se escribe el JSON estandarizado
     * @param accessDeniedException excepción lanzada por el motor de autorización
     * @throws IOException si falla la escritura en el flujo de salida HTTP
     */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        // Paso 1: Resolver el identificador de correlación vigente (X-Correlation-Id / MDC) y auditar el rechazo.
        String traceId = ApiResponse.resolveTraceId();
        recordAccessDeniedAudit(request, traceId, accessDeniedException);

        // Paso 2: Configurar encabezados HTTP 403 Forbidden y tipo de contenido JSON.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);

        // Paso 3: Construir y escribir el ErrorResponse estandarizado con path y traceId para trazabilidad.
        ErrorResponse errorResponse = ErrorResponse.builder()
                .success(false)
                .status(HttpStatus.FORBIDDEN.value())
                .error(HttpStatus.FORBIDDEN.getReasonPhrase())
                .errorCode("ACCESS_DENIED")
                .message("Acceso denegado: No posee los permisos ni el rol necesario para ejecutar esta acción.")
                .path(request.getRequestURI())
                .traceId(traceId)
                .timestamp(Instant.now())
                .build();

        objectMapper.writeValue(response.getOutputStream(), errorResponse);
    }

    /**
     * Persiste el intento de acceso no autorizado como evento {@code ACCESS_DENIED} de forma segura
     * sin comprometer la entrega de la respuesta HTTP 403 ante errores secundarios.
     *
     * @param request petición HTTP denegada
     * @param traceId identificador de correlación propagado
     * @param ex excepción de acceso denegado capturada
     */
    private void recordAccessDeniedAudit(
            HttpServletRequest request,
            String traceId,
            AccessDeniedException ex) {
        // Paso 1: Verificar disponibilidad del proveedor de auditoría (puede ser nulo en tests unitarios).
        if (auditLogServiceProvider == null) {
            return;
        }
        try {
            AuditLogService auditLogService = auditLogServiceProvider.getIfAvailable();
            if (auditLogService == null) {
                return;
            }
            // Paso 2: Extraer metadatos HTTP (IP, User-Agent, verbo y URI) mediante el resolver o fallback directo.
            AuditRequestMetadataResolver resolver = metadataResolverProvider != null
                    ? metadataResolverProvider.getIfAvailable()
                    : null;
            AuditRequestMetadataResolver.RequestMetadata reqMeta = resolver != null
                    ? resolver.extractFromRequest(request)
                    : new AuditRequestMetadataResolver.RequestMetadata(
                            request.getRemoteAddr(), request.getHeader("User-Agent"), request.getMethod(), request.getRequestURI());

            // Paso 3: Registrar el evento de seguridad ACCESS_DENIED preservando el mismo traceId de la respuesta.
            auditLogService.recordEvent(AuditEventCommand.builder()
                    .actionType(AuditActionType.ACCESS_DENIED)
                    .entityName("SecurityFilter")
                    .newState(Map.of("path", request.getRequestURI(), "reason", ex.getMessage() != null ? ex.getMessage() : "Forbidden"))
                    .ipAddress(reqMeta.ipAddress())
                    .userAgent(reqMeta.userAgent())
                    .httpMethod(reqMeta.httpMethod())
                    .endpoint(reqMeta.endpoint())
                    .httpStatus(HttpStatus.FORBIDDEN.value())
                    .traceId(traceId)
                    .details("Acceso denegado en filtro de seguridad")
                    .build());
        } catch (Exception auditEx) {
            // Paso 4: Registrar advertencia sin interferir con el flujo HTTP 403 al cliente.
            log.warn("No se pudo registrar ACCESS_DENIED en auditoría: {}", auditEx.getMessage());
        }
    }
}
