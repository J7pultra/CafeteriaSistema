package com.sistemacafe.controller;

import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.dto.AiAuditLogRequestDto;
import com.sistemacafe.dto.AuditLogResponseDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.dto.common.PagedResponse;
import com.sistemacafe.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Controlador REST para consulta de bitácora de auditoría y registro de ejecuciones críticas de IA.
 */
@RestController
@RequestMapping("/api/v1/audit-logs")
@RequiredArgsConstructor
@Tag(name = "Auditoría", description = "Bitácora inmutable de trazabilidad de negocio, seguridad e IA")
public class AuditLogController {

    private final AuditLogService auditLogService;

    @GetMapping
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    @Operation(summary = "Consultar bitácora de auditoría", description = "Lista registros inmutables paginados con filtros por actor, acción, entidad, traceId y rango de fechas")
    public ResponseEntity<ApiResponse<PagedResponse<AuditLogResponseDto>>> searchAuditLogs(
            @RequestParam(required = false) String actorUsername,
            @RequestParam(required = false) AuditActionType actionType,
            @RequestParam(required = false) String entityName,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 20, sort = "timestamp", direction = Sort.Direction.DESC) Pageable pageable) {
        Page<AuditLogResponseDto> page = auditLogService.searchAuditLogs(
                actorUsername, actionType, entityName, traceId, from, to, pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Registros de auditoría consultados exitosamente", page));
    }

    @PostMapping("/ai-tool")
    @PreAuthorize("hasAuthority('AUDIT_WRITE')")
    @Operation(summary = "Registrar ejecución de herramienta IA", description = "Persiste una acción ejecutada por el agente Gemini/WebMCP con traceId y puntuación de riesgo")
    public ResponseEntity<ApiResponse<AuditLogResponseDto>> recordAiToolExecution(
            @Valid @RequestBody AiAuditLogRequestDto requestDto) {
        AuditLogResponseDto saved = auditLogService.recordAiToolExecution(requestDto);
        return new ResponseEntity<>(
                ApiResponse.created("Evento de herramienta IA registrado en auditoría", saved),
                HttpStatus.CREATED);
    }
}
