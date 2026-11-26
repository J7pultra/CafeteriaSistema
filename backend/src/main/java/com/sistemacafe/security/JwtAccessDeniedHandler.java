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

@Slf4j
@Component
public class JwtAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;
    private final ObjectProvider<AuditLogService> auditLogServiceProvider;
    private final ObjectProvider<AuditRequestMetadataResolver> metadataResolverProvider;

    public JwtAccessDeniedHandler() {
        this(null, null);
    }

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

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        String traceId = ApiResponse.resolveTraceId();
        recordAccessDeniedAudit(request, traceId, accessDeniedException);

        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);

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

    private void recordAccessDeniedAudit(
            HttpServletRequest request,
            String traceId,
            AccessDeniedException ex) {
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
            log.warn("No se pudo registrar ACCESS_DENIED en auditoría: {}", auditEx.getMessage());
        }
    }
}
