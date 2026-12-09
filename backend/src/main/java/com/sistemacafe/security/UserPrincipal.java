package com.sistemacafe.security;

import com.sistemacafe.domain.model.Permission;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Principal de seguridad personalizado que implementa {@link UserDetails} para exponer tanto los
 * roles ({@code ROLE_*}) como los permisos granulares PBAC efectivos del usuario autenticado.
 *
 * <p>Centraliza la aplanación de roles y permisos en {@code GrantedAuthority} para habilitar
 * expresiones {@code hasAuthority('...')} y {@code hasRole('...')} en {@code @PreAuthorize},
 * además de exponer listas ordenadas empleadas por {@link JwtService} y controles anti-IDOR.
 */
@Getter
@AllArgsConstructor
public class UserPrincipal implements UserDetails {

    /** Identificador primario del usuario en la tabla {@code users}. */
    private final Long id;

    /** Nombre de usuario único utilizado como subject del JWT. */
    private final String username;

    /** Correo electrónico del usuario, usado en validaciones anti-IDOR y vínculo con {@code Customer}. */
    private final String email;

    /** Hash BCrypt de la contraseña del usuario. */
    private final String password;

    /** Indica si la cuenta se encuentra habilitada y operativa. */
    private final boolean enabled;

    /** Lista ordenada de nombres de roles asignados al usuario. */
    private final List<String> roles;

    /** Lista ordenada y deduplicada de permisos PBAC efectivos heredados de sus roles. */
    private final List<String> permissions;

    /** Colección inmutable unificada de roles y permisos expuesta a Spring Security. */
    private final Collection<? extends GrantedAuthority> authorities;

    /**
     * Construye un {@link UserPrincipal} cargando roles y sus permisos granulares en {@code authorities}.
     *
     * @param user entidad de usuario persistida con sus roles y permisos inicializados
     * @return principal de Spring Security listo para evaluación PBAC
     */
    public static UserPrincipal create(User user) {
        // Paso 1: Acumular de forma determinista roles, permisos y autoridades Spring sin duplicados.
        Set<String> roleNames = new LinkedHashSet<>();
        Set<String> permissionNames = new LinkedHashSet<>();
        Set<GrantedAuthority> grantedAuthorities = new LinkedHashSet<>();

        // Paso 2: Recorrer cada rol del usuario y expandir sus permisos granulares asociados.
        if (user.getRoles() != null) {
            for (Role role : user.getRoles()) {
                if (role.getName() != null && !role.getName().isBlank()) {
                    roleNames.add(role.getName());
                    grantedAuthorities.add(new SimpleGrantedAuthority(role.getName()));
                }
                if (role.getPermissions() != null) {
                    for (Permission permission : role.getPermissions()) {
                        if (permission.getName() != null && !permission.getName().isBlank()) {
                            permissionNames.add(permission.getName());
                            grantedAuthorities.add(new SimpleGrantedAuthority(permission.getName()));
                        }
                    }
                }
            }
        }

        // Paso 3: Ordenar roles y permisos para emitir claims JWT estables y predecibles.
        List<String> sortedRoles = roleNames.stream().sorted().toList();
        List<String> sortedPermissions = permissionNames.stream().sorted().toList();

        // Paso 4: Construir la instancia inmutable de UserPrincipal.
        return new UserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPassword(),
                user.isEnabled(),
                sortedRoles,
                sortedPermissions,
                Set.copyOf(grantedAuthorities)
        );
    }

    /**
     * Retorna las autoridades concedidas (roles y permisos PBAC) al usuario autenticado.
     *
     * @return colección inmutable de {@link GrantedAuthority}
     */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    /**
     * Retorna el hash de contraseña almacenado para verificación en {@code AuthenticationManager}.
     *
     * @return hash BCrypt de la contraseña
     */
    @Override
    public String getPassword() {
        return password;
    }

    /**
     * Retorna el identificador principal de acceso del usuario.
     *
     * @return nombre de usuario único
     */
    @Override
    public String getUsername() {
        return username;
    }

    /**
     * Indica si la cuenta no ha expirado (las cuentas del sistema no manejan expiración automática).
     *
     * @return siempre {@code true}
     */
    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    /**
     * Indica si la cuenta no se encuentra bloqueada por política externa.
     *
     * @return siempre {@code true}
     */
    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    /**
     * Indica si las credenciales no han expirado.
     *
     * @return siempre {@code true}
     */
    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    /**
     * Indica si la cuenta está habilitada; cuentas suspendidas retornan {@code false} y son rechazadas en login/JWT.
     *
     * @return estado {@code enabled} persistido en base de datos
     */
    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
