package com.sistemacafe.mcp;

import com.sistemacafe.mcp.tools.*;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.util.Arrays;
import java.util.List;

/**
 * Punto de entrada principal del Servidor MCP (Model Context Protocol) de Sistema Café Enterprise.
 *
 * <p>Arquitectura general: este microservicio actúa como capa de herramientas (Tool Server)
 * desacoplada para agentes inteligentes, exponiendo herramientas especializadas de dominio
 * cafetero (catálogo, inventario, comandas, fidelización, barismo y organización) mediante:</p>
 * <ul>
 *   <li>Transporte reactivo MCP sobre SSE (Server-Sent Events) administrado por Spring AI WebFlux.</li>
 *   <li>Puente HTTP REST/JSON ({@code /api/tools/call}) para clientes síncronos o backend orquestador.</li>
 * </ul>
 *
 * <p>Nota de inventario real de herramientas: {@link MethodToolCallbackProvider} escanea los
 * 6 beans de servicio inyectados y registra todos los métodos anotados con {@code @Tool}
 * (29 callbacks MCP totales al incluir alias de compatibilidad en catálogo), mientras que el
 * puente REST expone el catálogo canónico de 27 herramientas.</p>
 */
@SpringBootApplication
public class MainApplication {

    /**
     * Arranca el contexto de Spring Boot WebFlux e inicializa el servidor Netty reactivo
     * junto con el registro automático de callbacks MCP.
     *
     * @param args argumentos de línea de comandos recibidos al iniciar la JVM
     */
    public static void main(String[] args) {
        SpringApplication.run(MainApplication.class, args);
    }

    /**
     * Bean de registro central de herramientas para el protocolo MCP de Spring AI.
     *
     * <p>Inspecciona mediante reflexión las anotaciones {@code @Tool} y {@code @ToolParam} de los
     * 6 servicios de dominio para generar sus esquemas JSON (inputSchema) y exponerlos al
     * agente LLM conectado al endpoint SSE.</p>
     *
     * @param catalogTools herramientas de consulta, filtrado, creación y gestión de catálogo
     * @param inventoryTools herramientas de control de existencias, reposición y alertas críticas
     * @param orderTools herramientas de rastreo, listado, avance de estado y cancelación de órdenes
     * @param customerLoyaltyTools herramientas de perfil, puntos de lealtad y cálculo de descuentos
     * @param baristaExtractionTools herramientas paramétricas de extracción, blends y salud del sistema
     * @param businessOrganizationTools herramientas de información comercial y organigrama filtrado por rol
     * @return lista inmutable de {@link ToolCallback} consumida por el autoconfigurador MCP de Spring AI
     */
    @Bean
    public List<ToolCallback> mcpTools(
            CatalogTools catalogTools,
            InventoryTools inventoryTools,
            OrderTools orderTools,
            CustomerLoyaltyTools customerLoyaltyTools,
            BaristaExtractionTools baristaExtractionTools,
            BusinessOrganizationTools businessOrganizationTools) {

        // Delegamos a MethodToolCallbackProvider la introspección de @Tool sobre los 6 beans de dominio
        return Arrays.asList(
            MethodToolCallbackProvider.builder()
                .toolObjects(
                    catalogTools,
                    inventoryTools,
                    orderTools,
                    customerLoyaltyTools,
                    baristaExtractionTools,
                    businessOrganizationTools
                )
                .build()
                .getToolCallbacks()
        );
    }
}
