// ============================================================================
// Rol arquitectónico: Entidad JPA de seguridad (`permissions`) que materializa
// capacidades atómicas del modelo de control de acceso basado en permisos (PBAC),
// agrupadas por módulo funcional y vinculadas dinámicamente a `Role`.
// ============================================================================
package com.sistemacafe.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * Permiso granular de autorización asociado dinámicamente a roles (PBAC).
 * <p>
 * Mapea la tabla {@code permissions} con índice único lógico en {@code name} (por ejemplo
 * {@code PRODUCT_READ}, {@code ORDER_STATUS_UPDATE}, {@code AUDIT_READ}) e índice por
 * {@code module} para organizar el catálogo de permisos sembrado por {@code DataInitializer}.
 * La igualdad entre instancias se evalúa únicamente por {@code name}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@Entity
@Table(
        name = "permissions",
        indexes = {
                @Index(name = "idx_permissions_name", columnList = "name"),
                @Index(name = "idx_permissions_module", columnList = "module")
        }
)
public class Permission {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Identificador único de la autoridad evaluada en {@code @PreAuthorize} y claims JWT. */
    @EqualsAndHashCode.Include
    @Column(name = "name", length = 80, unique = true, nullable = false)
    private String name;

    @Column(name = "description", length = 200)
    private String description;

    /** Módulo de negocio al que pertenece el permiso ({@code PRODUCTS}, {@code ORDERS}, {@code AUDIT}, etc.). */
    @Column(name = "module", length = 50, nullable = false)
    private String module;
}
