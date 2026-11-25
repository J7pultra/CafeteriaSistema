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
 * Principal autenticado que expone tanto los roles como los permisos granulares efectivos del usuario.
 */
@Getter
@AllArgsConstructor
public class UserPrincipal implements UserDetails {

    private final Long id;
    private final String username;
    private final String email;
    private final String password;
    private final boolean enabled;
    private final List<String> roles;
    private final List<String> permissions;
    private final Collection<? extends GrantedAuthority> authorities;

    /**
     * Construye un {@link UserPrincipal} cargando roles y sus permisos granulares en {@code authorities}.
     *
     * @param user entidad de usuario persistida
     * @return principal de Spring Security listo para evaluación PBAC
     */
    public static UserPrincipal create(User user) {
        Set<String> roleNames = new LinkedHashSet<>();
        Set<String> permissionNames = new LinkedHashSet<>();
        Set<GrantedAuthority> grantedAuthorities = new LinkedHashSet<>();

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

        List<String> sortedRoles = roleNames.stream().sorted().toList();
        List<String> sortedPermissions = permissionNames.stream().sorted().toList();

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

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
