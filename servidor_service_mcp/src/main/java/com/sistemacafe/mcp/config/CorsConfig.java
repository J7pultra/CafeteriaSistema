package com.sistemacafe.mcp.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.CorsRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;

/**
 * Configuración global de CORS (Cross-Origin Resource Sharing) para el entorno reactivo WebFlux.
 *
 * <p>Permite que clientes web, gateways o inspectores MCP externos establezcan flujos SSE
 * ({@code /mcp/sse}) e invoquen el puente HTTP ({@code /api/tools/call}) desde otros orígenes,
 * exponiendo la cabecera {@code X-Correlation-Id} para trazabilidad distribuida en navegador.</p>
 */
@Configuration
public class CorsConfig implements WebFluxConfigurer {

    /**
     * Registra las reglas de intercambio de recursos de origen cruzado sobre todas las rutas.
     *
     * @param registry registro de mapeos CORS proporcionado por Spring WebFlux
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // Se habilita acceso amplio sobre todos los endpoints (SSE y puente REST) exponiendo la cabecera de correlación
        registry.addMapping("/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("X-Correlation-Id");
    }
}
