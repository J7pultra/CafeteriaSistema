package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * DTO de salida estructurada para la formulación de mezclas de café (blends) de especialidad.
 *
 * <p>Es producido por la herramienta {@code formular_blend_cafe} en {@code BaristaExtractionTools}
 * y serializado a JSON por Spring AI (vía SSE) o {@code ToolRestController} para que el agente
 * entregue proporciones exactas de orígenes y perfil sensorial al usuario.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BlendFormulationDto {
    /** Nombre comercial sugerido para la mezcla formulada (ejemplo: {@code Blend Espresso Maestro de la Casa}). */
    private String blendName;
    /** Método o entorno de servicio recomendado (barra de espresso, filtrados, leche o cold brew). */
    private String suitability;
    /** Nivel de tueste sugerido para equilibrar solubilidad y dulzor ({@code LIGHT}, {@code MEDIUM}, {@code MEDIUM_DARK}). */
    private String recommendedRoast;
    /** Descripción de notas sensoriales esperadas en taza (aroma, cuerpo, acidez y retrogusto). */
    private String overallProfile;
    /** Lista ordenada de orígenes componentes con claves {@code origen}, {@code porcentaje} y {@code rol}. */
    private List<Map<String, Object>> components;
    /** Nota técnica resumen orientada al barista o cliente final sobre la fórmula resultante. */
    private String message;
}
