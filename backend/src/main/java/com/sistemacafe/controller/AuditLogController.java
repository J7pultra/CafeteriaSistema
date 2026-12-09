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
 * Controlador REST encargado de exponer la consulta filtrada de la bitácora inmutable de
 * auditoría y el endpoint de ingesta para eventos críticos ejecutados por el asistente de IA.
 *
 * <p>Todos los endpoints bajo {@code /api/v1/audit-logs} están protegidos por autorización PBAC
 * mediante {@link PreAuthorize}, separando explícitamente los privilegios de lectura forense
 * ({@code AUDIT_READ}) de los de escritura de telemetría IA ({@code AUDIT_WRITE}).
 */
@RestController
@RequestMapping("/api/v1/audit-logs")
@RequiredArgsConstructor
@Tag(name = "Auditoría", description = "Bitácora inmutable de trazabilidad de negocio, seguridad e IA")
public class AuditLogController {

    private final AuditLogService auditLogService;

    /**
     * Consulta la bitácora de auditoría con soporte de paginación y filtros dinámicos combinables.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('AUDIT_READ')")}: restringido exclusivamente a
     * roles administrativos (ej. {@code ROLE_ADMIN}) con permiso de lectura de bitácora.
     *
     * @param actorUsername filtro opcional por nombre de usuario que ejecutó la acción
     * @param actionType filtro opcional por tipo de evento ({@link AuditActionType})
     * @param entityName filtro opcional por nombre lógico de entidad afectada
     * @param traceId filtro opcional por identificador de correlación {@code X-Correlation-Id}
     * @param from límite inferior inclusivo en formato ISO-8601 para la marca temporal
     * @param to límite superior inclusivo en formato ISO-8601 para la marca temporal
     * @param pageable configuración de paginación y ordenamiento (por defecto 20 registros descendentes por timestamp)
     * @return respuesta estandarizada {@link ApiResponse} con página de {@link AuditLogResponseDto}
     */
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
        // Paso 1: Delegar la consulta con especificaciones JPA dinámicas al servicio de auditoría.
        Page<AuditLogResponseDto> page = auditLogService.searchAuditLogs(
                actorUsername, actionType, entityName, traceId, from, to, pageable);
        // Paso 2: Envolver la página resultante dentro del sobre uniforme ApiResponse/PagedResponse.
        return ResponseEntity.ok(ApiResponse.fromPage("Registros de auditoría consultados exitosamente", page));
    }

    /**
     * Registra un evento de auditoría originado por la ejecución de herramientas del agente IA (Gemini/WebMCP).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('AUDIT_WRITE')")}: habilitado para personal operativo
     * y administradores que operan o auditan herramientas inteligentes, garantizando sanitización previa
     * de payloads y propagación de {@code traceId}.
     *
     * @param requestDto DTO validado con el detalle de la herramienta IA invocada y su evaluación de riesgo
     * @return respuesta HTTP 201 Created con el registro de auditoría persistido
     */
    @PostMapping("/ai-tool")
    @PreAuthorize("hasAuthority('AUDIT_WRITE')")
    @Operation(summary = "Registrar ejecución de herramienta IA", description = "Persiste una acción ejecutada por el agente Gemini/WebMCP con traceId y puntuación de riesgo")
    public ResponseEntity<ApiResponse<AuditLogResponseDto>> recordAiToolExecution(
            @Valid @RequestBody AiAuditLogRequestDto requestDto) {
        // Paso 1: Validar y persistir el evento IA aplicando sanitización anti-fuga de secretos y traceId activo.
        AuditLogResponseDto saved = auditLogService.recordAiToolExecution(requestDto);
        // Paso 2: Retornar HTTP 201 Created con el registro creado y metadatos de trazabilidad.
        return new ResponseEntity<>(
                ApiResponse.created("Evento de herramienta IA registrado en auditoría", saved),
                HttpStatus.CREATED);
    }
}
