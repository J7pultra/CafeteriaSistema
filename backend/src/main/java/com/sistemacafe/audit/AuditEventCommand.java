package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;
import lombok.Builder;
import lombok.Getter;

/**
 * Comando inmutable que transporta todos los metadatos técnicos y de negocio necesarios
 * para construir y persistir un registro en el historial de auditoría ({@code audit_logs}).
 *
 * <p>Actúa como objeto de transferencia interno entre los productores de eventos
 * ({@link AuditAspect}, {@link SecurityAuditListener}) y el servicio de persistencia
 * {@link com.sistemacafe.service.AuditLogService}. Los campos opcionales como actor,
 * metadatos HTTP o {@code traceId} pueden omitirse para que el servicio los complete
 * automáticamente desde el contexto activo de ejecución.
 */
@Getter
@Builder
public class AuditEventCommand {

    /** Nombre de usuario que originó la operación; si es nulo se resuelve desde el contexto de seguridad. */
    private final String actorUsername;

    /** Resumen de roles del actor autenticado (ej. {@code ROLE_ADMIN,ROLE_MANAGER}). */
    private final String actorRole;

    /** Tipo de acción auditada (creación, modificación, cambio de estado, autenticación, etc.). */
    private final AuditActionType actionType;

    /** Nombre lógico de la entidad o subsistema afectado (ej. {@code Order}, {@code Product}, {@code Authentication}). */
    private final String entityName;

    /** Identificador en formato texto del recurso afectado, cuando aplica. */
    private final String entityId;

    /** Snapshot del estado previo a la operación antes de su serialización y sanitización JSON. */
    private final Object previousState;

    /** Snapshot o DTO del estado resultante tras la operación antes de su serialización y sanitización JSON. */
    private final Object newState;

    /** Dirección IP de origen del cliente resuelta desde cabeceras proxy o conexión directa. */
    private final String ipAddress;

    /** Cabecera {@code User-Agent} truncada del cliente solicitante. */
    private final String userAgent;

    /** Verbo HTTP de la petición entrante ({@code GET}, {@code POST}, {@code PATCH}, etc.). */
    private final String httpMethod;

    /** Ruta URI del endpoint invocado. */
    private final String endpoint;

    /** Código de estado HTTP representativo del resultado de la operación. */
    private final Integer httpStatus;

    /** Identificador de trazabilidad distribuida propagado vía {@code X-Correlation-Id} y MDC. */
    private final String traceId;

    /** Puntaje de riesgo heurístico asignado al evento (si es nulo se calcula según la acción). */
    private final Integer riskScore;

    /** Descripción legible en lenguaje natural del evento auditado. */
    private final String details;
}
