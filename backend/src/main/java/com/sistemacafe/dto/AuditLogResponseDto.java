package com.sistemacafe.dto;

import com.sistemacafe.domain.enums.AuditActionType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * DTO de lectura para consultar registros inmutables de auditoría.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditLogResponseDto {

    private Long id;
    private Instant timestamp;
    private String actorUsername;
    private String actorRole;
    private AuditActionType actionType;
    private String entityName;
    private String entityId;
    private String previousStateJson;
    private String newStateJson;
    private String ipAddress;
    private String userAgent;
    private String httpMethod;
    private String endpoint;
    private Integer httpStatus;
    private String traceId;
    private Integer riskScore;
    private String details;
}
