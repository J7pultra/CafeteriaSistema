package com.sistemacafe.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración de documentación interactiva OpenAPI 3 / Swagger UI para la API REST del sistema.
 *
 * <p>Expone la metadata descriptiva global (título, versión, contacto y licencia) consumida por
 * {@code springdoc-openapi} en los endpoints {@code /v3/api-docs} y {@code /swagger-ui.html}.
 */
@Configuration
public class OpenApiConfig {

    /**
     * Define el descriptor principal {@link OpenAPI} publicado en Swagger UI.
     *
     * @return instancia configurada de {@link OpenAPI} con información general de la API
     */
    @Bean
    public OpenAPI coffeeEnterpriseOpenAPI() {
        // Construir la ficha institucional, versión y licencia mostradas en la portada de Swagger UI.
        return new OpenAPI()
                .info(new Info()
                        .title("Coffee Enterprise API - Sistema de Gestión y Ventas de Café")
                        .description("API RESTful enterprise para la gestión de clientes, catálogo de café de especialidad, órdenes transaccionales y métricas de negocio.")
                        .version("v1.0.0")
                        .contact(new Contact()
                                .name("Equipo de Ingeniería de Software Enterprise")
                                .email("soporte@sistemacafe.com"))
                        .license(new License()
                                .name("Apache 2.0")
                                .url("https://www.apache.org/licenses/LICENSE-2.0.html")));
    }
}
