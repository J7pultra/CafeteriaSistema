package com.sistemacafe.service;

import com.sistemacafe.audit.AuditEventCommand;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.dto.AiAuditLogRequestDto;
import com.sistemacafe.dto.AuditLogResponseDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;

/**
 * Contrato de servicios para registro inmutable y consulta filtrada de auditoría del sistema.
 */
public interface AuditLogService {

    /**
     * Persiste un evento inmutable de auditoría sanitizando estados previos y posteriores.
     *
     * @param command comando con actor, acción, entidad, metadatos HTTP y traza
     * @return registro persistido en la bitácora
     */
    AuditLogResponseDto recordEvent(AuditEventCommand command);

    /**
     * Registra la ejecución de una herramienta invocada por el agente IA / WebMCP.
     *
     * @param requestDto datos de la herramienta ejecutada, riesgo y trazabilidad
     * @return registro persistido con acción {@link AuditActionType#AI_TOOL_EXECUTION}
     */
    AuditLogResponseDto recordAiToolExecution(AiAuditLogRequestDto requestDto);

    /**
     * Consulta registros de auditoría paginados aplicando filtros combinables por actor, acción, entidad, traza y fechas.
     *
     * @param actorUsername filtro opcional por nombre de usuario actor
     * @param actionType filtro opcional por tipo de acción auditada
     * @param entityName filtro opcional por nombre de entidad afectada
     * @param traceId filtro opcional por identificador de correlación
     * @param from fecha/hora inicial inclusiva
     * @param to fecha/hora final inclusiva
     * @param pageable configuración de paginación y ordenamiento
     * @return página de registros de auditoría coincidentes
     */
    Page<AuditLogResponseDto> searchAuditLogs(
            String actorUsername,
            AuditActionType actionType,
            String entityName,
            String traceId,
            Instant from,
            Instant to,
            Pageable pageable);
}
