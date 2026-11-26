package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;
import lombok.Builder;
import lombok.Getter;

/**
 * Comando inmutable con los metadatos necesarios para persistir un evento de auditoría.
 */
@Getter
@Builder
public class AuditEventCommand {

    private final String actorUsername;
    private final String actorRole;
    private final AuditActionType actionType;
    private final String entityName;
    private final String entityId;
    private final Object previousState;
    private final Object newState;
    private final String ipAddress;
    private final String userAgent;
    private final String httpMethod;
    private final String endpoint;
    private final Integer httpStatus;
    private final String traceId;
    private final Integer riskScore;
    private final String details;
}
