package com.sistemacafe.service.impl;

import com.sistemacafe.audit.AuditEventCommand;
import com.sistemacafe.audit.AuditRequestMetadataResolver;
import com.sistemacafe.audit.AuditSanitizer;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.model.AuditLog;
import com.sistemacafe.domain.repository.AuditLogRepository;
import com.sistemacafe.dto.AiAuditLogRequestDto;
import com.sistemacafe.dto.AuditLogResponseDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.service.AuditLogService;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementación de {@link AuditLogService} para persistencia inmutable y búsqueda multicriterio de auditoría.
 */
@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final AuditSanitizer auditSanitizer;
    private final AuditRequestMetadataResolver metadataResolver;

    /**
     * Registra un evento de auditoría en una transacción independiente ({@code REQUIRES_NEW})
     * para garantizar trazabilidad incluso si la operación principal falla o hace rollback.
     *
     * @param command comando con actor, acción, estados antes/después y metadatos HTTP.
     * @return DTO del registro de auditoría recién persistido.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditLogResponseDto recordEvent(AuditEventCommand command) {
        // Paso 1: Resolver actor e información de petición HTTP activa desde contexto de seguridad/request
        AuditRequestMetadataResolver.ActorMetadata actor = metadataResolver.resolveCurrentActor();
        AuditRequestMetadataResolver.RequestMetadata request = metadataResolver.resolveCurrentRequest();

        String actorUsername = StringUtils.hasText(command.getActorUsername())
                ? command.getActorUsername()
                : actor.username();
        String actorRole = StringUtils.hasText(command.getActorRole())
                ? command.getActorRole()
                : actor.roleSummary();
        String traceId = StringUtils.hasText(command.getTraceId())
                ? command.getTraceId()
                : ApiResponse.resolveTraceId();

        // Paso 2: Sanitizar JSONs/detalles (evitar secretos y PII sensible) y truncar a límites de columna SQL
        AuditLog logEntry = AuditLog.builder()
                .timestamp(Instant.now())
                .actorUsername(truncate(actorUsername, 80))
                .actorRole(truncate(actorRole, 150))
                .actionType(command.getActionType())
                .entityName(truncate(command.getEntityName(), 80))
                .entityId(truncate(command.getEntityId(), 80))
                .previousStateJson(auditSanitizer.toSanitizedJson(command.getPreviousState()))
                .newStateJson(auditSanitizer.toSanitizedJson(command.getNewState()))
                .ipAddress(truncate(defaultString(command.getIpAddress(), request.ipAddress()), 64))
                .userAgent(truncate(defaultString(command.getUserAgent(), request.userAgent()), 255))
                .httpMethod(truncate(defaultString(command.getHttpMethod(), request.httpMethod()), 16))
                .endpoint(truncate(defaultString(command.getEndpoint(), request.endpoint()), 255))
                .httpStatus(command.getHttpStatus())
                .traceId(truncate(traceId, 64))
                .riskScore(command.getRiskScore())
                .details(truncate(auditSanitizer.sanitizeText(command.getDetails()), 500))
                .build();

        return toResponseDto(auditLogRepository.save(logEntry));
    }

    /**
     * Registra la ejecución o bloqueo de una herramienta MCP del agente IA como evento {@code AI_TOOL_EXECUTION}.
     *
     * @param requestDto datos de herramienta, actor, bloqueo RBAC y resumen de argumentos/resultado.
     * @return registro persistido en la bitácora de auditoría.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditLogResponseDto recordAiToolExecution(AiAuditLogRequestDto requestDto) {
        Map<String, Object> aiPayload = new LinkedHashMap<>();
        aiPayload.put("toolName", requestDto.getToolName());
        aiPayload.put("blocked", Boolean.TRUE.equals(requestDto.getBlocked()));
        aiPayload.put("argumentsSummary", requestDto.getArgumentsSummary());
        aiPayload.put("resultSummary", requestDto.getResultSummary());

        String entityName = StringUtils.hasText(requestDto.getEntityName())
                ? requestDto.getEntityName()
                : "MCP:" + requestDto.getToolName();

        AuditEventCommand command = AuditEventCommand.builder()
                .actorUsername(requestDto.getActorUsername())
                .actorRole(requestDto.getActorRole())
                .actionType(AuditActionType.AI_TOOL_EXECUTION)
                .entityName(entityName)
                .entityId(requestDto.getEntityId())
                .newState(aiPayload)
                .httpStatus(Boolean.TRUE.equals(requestDto.getBlocked()) ? 403 : 200)
                .traceId(requestDto.getTraceId())
                .riskScore(requestDto.getRiskScore())
                .details(requestDto.getDetails())
                .build();

        return recordEvent(command);
    }

    /** Consulta paginada de bitácora filtrando dinámicamente por actor, acción, entidad, traceId y rango temporal. */
    @Override
    @Transactional(readOnly = true)
    public Page<AuditLogResponseDto> searchAuditLogs(
            String actorUsername,
            AuditActionType actionType,
            String entityName,
            String traceId,
            Instant from,
            Instant to,
            Pageable pageable) {
        Specification<AuditLog> spec = buildSearchSpecification(
                actorUsername, actionType, entityName, traceId, from, to);
        return auditLogRepository.findAll(spec, pageable).map(this::toResponseDto);
    }

    /** Construye predicados JPA Criteria opcionales según los filtros no nulos recibidos. */
    private Specification<AuditLog> buildSearchSpecification(
            String actorUsername,
            AuditActionType actionType,
            String entityName,
            String traceId,
            Instant from,
            Instant to) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(actorUsername)) {
                predicates.add(cb.like(cb.lower(root.get("actorUsername")),
                        "%" + actorUsername.trim().toLowerCase() + "%"));
            }
            if (actionType != null) {
                predicates.add(cb.equal(root.get("actionType"), actionType));
            }
            if (StringUtils.hasText(entityName)) {
                predicates.add(cb.like(cb.lower(root.get("entityName")),
                        "%" + entityName.trim().toLowerCase() + "%"));
            }
            if (StringUtils.hasText(traceId)) {
                predicates.add(cb.equal(root.get("traceId"), traceId.trim()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("timestamp"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("timestamp"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /** Proyecta la entidad {@link AuditLog} al DTO público de consulta. */
    private AuditLogResponseDto toResponseDto(AuditLog entity) {
        return AuditLogResponseDto.builder()
                .id(entity.getId())
                .timestamp(entity.getTimestamp())
                .actorUsername(entity.getActorUsername())
                .actorRole(entity.getActorRole())
                .actionType(entity.getActionType())
                .entityName(entity.getEntityName())
                .entityId(entity.getEntityId())
                .previousStateJson(entity.getPreviousStateJson())
                .newStateJson(entity.getNewStateJson())
                .ipAddress(entity.getIpAddress())
                .userAgent(entity.getUserAgent())
                .httpMethod(entity.getHttpMethod())
                .endpoint(entity.getEndpoint())
                .httpStatus(entity.getHttpStatus())
                .traceId(entity.getTraceId())
                .riskScore(entity.getRiskScore())
                .details(entity.getDetails())
                .build();
    }

    /** Devuelve {@code preferred} si contiene texto útil, o en caso contrario {@code fallback}. */
    private String defaultString(String preferred, String fallback) {
        return StringUtils.hasText(preferred) ? preferred : fallback;
    }

    /** Trunca cadenas largas para ajustarse a las restricciones de longitud en base de datos. */
    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
