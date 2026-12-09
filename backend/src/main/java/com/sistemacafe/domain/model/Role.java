// ============================================================================
// Rol arquitectónico: Entidad JPA de seguridad (`roles`) que actúa como
// contenedor extensible de permisos granulares (`roles_permissions`) dentro
// del esquema híbrido RBAC/PBAC de Spring Security.
// ============================================================================
package com.sistemacafe.domain.model;

import com.sistemacafe.domain.enums.RoleType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.HashSet;
import java.util.Set;

/**
 * Rol de seguridad extensible en base de datos asociado a permisos granulares (PBAC).
 * <p>
 * Almacena el nombre del rol como cadena única ({@code name}) en lugar de un {@code @Enumerated}
 * cerrado para permitir roles futuros sin migraciones de tipo enum, manteniendo compatibilidad
 * con {@link RoleType} mediante {@link RoleBuilder}. Carga sus permisos mediante
 * {@code @ManyToMany(fetch = FetchType.EAGER)} a través de {@code roles_permissions} para
 * hidratar las autoridades de seguridad en la construcción de {@code UserPrincipal}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = "permissions")
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@Entity
@Table(name = "roles")
public class Role {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Nombre único del rol (ej. {@code ROLE_ADMIN}, {@code ROLE_BARISTA}, {@code ROLE_CUSTOMER}). */
    @EqualsAndHashCode.Include
    @Column(name = "name", length = 60, unique = true, nullable = false)
    private String name;

    @Column(name = "description", length = 150)
    private String description;

    /** Conjunto de permisos PBAC asignados al rol mediante la tabla intermedia {@code roles_permissions}. */
    @Builder.Default
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "roles_permissions",
            joinColumns = @JoinColumn(name = "role_id", referencedColumnName = "id"),
            inverseJoinColumns = @JoinColumn(name = "permission_id", referencedColumnName = "id")
    )
    private Set<Permission> permissions = new HashSet<>();

    /**
     * Asocia un permiso granular al conjunto de permisos del rol ignorando referencias nulas.
     *
     * @param permission permiso a asignar al rol
     */
    public void addPermission(Permission permission) {
        if (permission != null) {
            this.permissions.add(permission);
        }
    }

    /**
     * Extensión del builder de Lombok para aceptar tanto cadenas como constantes de {@link RoleType}
     * sin acoplar la columna {@code roles.name} a un enum cerrado.
     */
    public static class RoleBuilder {

        /**
         * Establece el nombre textual del rol en construcción.
         *
         * @param name nombre único del rol
         * @return la propia instancia del builder
         */
        public RoleBuilder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * Sobrecarga conveniente que convierte un valor {@link RoleType} a su nombre de constante.
         *
         * @param roleType enumeración del rol base o {@code null}
         * @return la propia instancia del builder
         */
        public RoleBuilder name(RoleType roleType) {
            this.name = roleType != null ? roleType.name() : null;
            return this;
        }
    }
}
