// ============================================================================
// Rol arquitectónico: Punto de entrada principal (bootstrap) del backend Spring
// Boot `coffee-enterprise-backend`. Orquesta el escaneo de componentes del
// paquete raíz `com.sistemacafe` (seguridad JWT/PBAC, auditoría AOP, caché
// Redis, repositorios JPA y controladores REST).
// ============================================================================
package com.sistemacafe;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Clase de arranque principal del sistema empresarial de gestión y ventas de cafetería.
 * <p>
 * Mediante {@link SpringBootApplication} habilita la autoconfiguración de Spring Boot,
 * el registro de configuración explícita y el escaneo de componentes bajo el paquete
 * {@code com.sistemacafe}, inicializando el servidor Tomcat embebido y el contexto IoC.
 */
@SpringBootApplication
public class SistemaCafeApplication {

    /**
     * Inicia la aplicación Spring Boot levantando el contenedor web y los beans del dominio.
     *
     * @param args argumentos de línea de comandos recibidos por la JVM al iniciar el servicio
     */
    public static void main(String[] args) {
        SpringApplication.run(SistemaCafeApplication.class, args);
    }
}
