package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * DTO de diagnóstico técnico integral devuelto por {@code BaristaExtractionTools.diagnosticarSaludSistema}.
 *
 * <p>Consolida estado operativo del servidor MCP, verificación de conectividad hacia el backend
 * REST ({@code backend:8080}), marca temporal, consumo de memoria heap JVM y métricas del dashboard.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SystemHealthDto {
    /** Estado general reportado por el servidor MCP (ejemplo: {@code OPERATIVO}). */
    private String status;
    /** Identificación del protocolo y versión del stack Spring AI MCP. */
    private String mcpProtocol;
    /** Descripción de los transportes habilitados (SSE y puente REST). */
    private String transport;
    /** Conteo de herramientas reportado en el diagnóstico de salud. */
    private Integer toolCount;
    /** Resultado de la sonda HTTP hacia {@code /v3/api-docs} del backend principal. */
    private Boolean backendConnected;
    /** URL base del backend REST evaluado durante el diagnóstico. */
    private String backendUrl;
    /** Marca de tiempo Unix en milisegundos del momento de ejecución del diagnóstico. */
    private Long timestamp;
    /** Mapa con métricas de memoria JVM en MB ({@code memoriaUsadaMb}, {@code memoriaTotalMb}, {@code memoriaMaxMb}) y métricas del dashboard backend. */
    private Map<String, Object> details;
}
