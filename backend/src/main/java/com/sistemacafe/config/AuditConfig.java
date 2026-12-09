package com.sistemacafe.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * Configuración central de auditoría automática de entidades JPA mediante Spring Data JPA.
 *
 * <p>Al habilitar {@link EnableJpaAuditing} referenciando el bean {@code auditorAware},
 * las entidades que extienden {@code AuditableEntity} completan de forma transparente
 * sus columnas {@code createdBy}, {@code lastModifiedBy}, {@code createdAt} y {@code updatedAt}
 * durante cada operación de persistencia o actualización.
 */
@Configuration
@EnableJpaAuditing(auditorAwareRef = "auditorAware")
public class AuditConfig {

    /**
     * Expone el proveedor de identidad actual requerido por Spring Data JPA Auditing
     * para resolver el usuario responsable de cada cambio en base de datos.
     *
     * @return instancia de {@link AuditorAwareImpl} respaldada por {@code SecurityContextHolder}
     */
    @Bean
    public AuditorAware<String> auditorAware() {
        // Delegar la resolución del auditor activo al componente integrado con Spring Security.
        return new AuditorAwareImpl();
    }
}
