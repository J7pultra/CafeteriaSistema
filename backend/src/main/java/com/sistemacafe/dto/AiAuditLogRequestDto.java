package com.sistemacafe.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Solicitud para registrar ejecuciones críticas de herramientas del agente IA / MCP.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AiAuditLogRequestDto {

    @NotBlank(message = "El nombre de la herramienta MCP es obligatorio")
    @Size(max = 80)
    private String toolName;

    @Size(max = 80)
    private String actorUsername;

    @Size(max = 120)
    private String actorRole;

    @Size(max = 80)
    private String entityName;

    @Size(max = 80)
    private String entityId;

    private String argumentsSummary;

    private String resultSummary;

    @Min(0)
    @Max(100)
    private Integer riskScore;

    @Size(max = 64)
    private String traceId;

    private Boolean blocked;

    @Size(max = 400)
    private String details;
}
