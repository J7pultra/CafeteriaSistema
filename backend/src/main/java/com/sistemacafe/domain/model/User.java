// ============================================================================
// Rol arquitectónico: Entidad JPA de identidad y credenciales (`users`),
// base de autenticación JWT y autorización RBAC/PBAC mediante su relación
// `user_roles` hacia {@link Role} y {@link Permission}.
// ============================================================================
package com.sistemacafe.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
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
 * Entidad persistente de cuenta de usuario para personal interno (administradores, baristas)
 * y clientes autenticados en la plataforma.
 * <p>
 * Características arquitectónicas clave:
 * <ul>
 *   <li>Restricciones de unicidad {@code uk_users_username} y {@code uk_users_email} junto con
 *       índices dedicados para login indistinto por usuario o correo.</li>
 *   <li>Excluye {@code password} y {@code roles} en {@code toString()} para impedir fugas de
 *       hashes BCrypt en logs o trazas de auditoría.</li>
 *   <li>Relación {@code @ManyToMany(fetch = FetchType.EAGER)} hacia {@link Role} sobre la tabla
 *       {@code user_roles} para resolver autoridades durante la autenticación Spring Security.</li>
 *   <li>Hereda de {@link AuditableEntity} auditoría temporal, de actor y control optimista.</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = {"password", "roles"})
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@Entity
@Table(
    name = "users",
    indexes = {
        @Index(name = "idx_users_username", columnList = "username"),
        @Index(name = "idx_users_email", columnList = "email")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_users_username", columnNames = "username"),
        @UniqueConstraint(name = "uk_users_email", columnNames = "email")
    }
)
public class User extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @EqualsAndHashCode.Include
    @Column(name = "username", nullable = false, length = 50)
    private String username;

    @EqualsAndHashCode.Include
    @Column(name = "email", nullable = false, length = 100)
    private String email;

    /** Hash BCrypt (factor 12 en {@code SecurityConfig}) de la contraseña del usuario. */
    @Column(name = "password", nullable = false, length = 255)
    private String password;

    /** Habilitación operativa de la cuenta; cuentas suspendidas ({@code false}) no pueden autenticarse. */
    @Builder.Default
    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Builder.Default
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "user_roles",
        joinColumns = @JoinColumn(name = "user_id", referencedColumnName = "id"),
        inverseJoinColumns = @JoinColumn(name = "role_id", referencedColumnName = "id")
    )
    private Set<Role> roles = new HashSet<>();

    /**
     * Agrega un rol al conjunto de roles asignados al usuario.
     *
     * @param role entidad {@link Role} a vincular con el usuario
     */
    public void addRole(Role role) {
        this.roles.add(role);
    }

    /**
     * Retira un rol del conjunto de roles asignados al usuario.
     *
     * @param role entidad {@link Role} a desvincular del usuario
     */
    public void removeRole(Role role) {
        this.roles.remove(role);
    }
}
