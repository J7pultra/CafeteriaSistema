package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * DTO de salida estructurada para recetas paramétricas de extracción de café.
 *
 * <p>Devuelto por la herramienta {@code calcular_receta_extraccion} en {@code BaristaExtractionTools},
 * encapsula las variables físicas de preparación (dosis, volumen de agua, ratio, temperatura,
 * granulometría y tiempos de vertido) adaptadas al método y nivel de tueste.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrewRecipeDto {
    /** Nombre descriptivo del método de extracción calculado (ej. Chemex, Hario V60, Espresso 1:2). */
    private String method;
    /** Nivel de tueste normalizado utilizado para calibrar la temperatura ({@code LIGHT}, {@code MEDIUM}, {@code DARK}). */
    private String roastLevel;
    /** Dosis de café molido en seco expresada en gramos. */
    private Double coffeeGrams;
    /** Volumen objetivo de agua o rendimiento líquido en mililitros (en espresso representa el yield en taza). */
    private Double waterVolumeMl;
    /** Proporción masa-agua o masa-rendimiento en notación estándar de barismo (ej. {@code 1:15}, {@code 1:2}). */
    private String brewRatio;
    /** Temperatura recomendada del agua en grados Celsius según el grado de tueste y método. */
    private Integer waterTemperatureCelsius;
    /** Perfil de granulometría del molino recomendado para evitar canalización o sobreextracción. */
    private String grindProfile;
    /** Ventana de tiempo total estimada de contacto o extracción (ej. {@code 2:45 - 3:15 min}). */
    private String totalTimeEstimate;
    /** Secuencia cronológica de pasos operativos incluyendo volúmenes parciales de pre-infusión y vertidos. */
    private List<String> steps;
    /** Recomendación práctica de ajuste sensorial y control de calidad en barra. */
    private String baristaTip;
}
