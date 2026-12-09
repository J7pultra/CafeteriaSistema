package com.sistemacafe.security;

import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementación personalizada de {@link UserDetailsService} encargada de cargar desde PostgreSQL
 * la cuenta de usuario junto con sus roles y permisos granulares (PBAC) en una sola consulta optimizada.
 *
 * <p>Soporta autenticación dual permitiendo iniciar sesión o validar tokens JWT tanto por
 * {@code username} como por correo electrónico ({@code email}).
 */
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    /**
     * Carga los detalles de seguridad de un usuario buscando primero por {@code username} y,
     * como alternativa, por {@code email} junto con su grafo de roles y permisos.
     *
     * @param usernameOrEmail nombre de usuario o dirección de correo electrónico del solicitante
     * @return instancia {@link UserPrincipal} con roles y permisos granulares cargados
     * @throws UsernameNotFoundException si no existe ningún usuario registrado con ese identificador
     */
    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String usernameOrEmail) throws UsernameNotFoundException {
        // Paso 1: Buscar usuario con fetch join de roles y permisos por username o correo electrónico.
        User user = userRepository.findByUsernameWithRoles(usernameOrEmail)
                .or(() -> userRepository.findByEmailWithRoles(usernameOrEmail))
                .orElseThrow(() -> new UsernameNotFoundException("Usuario no encontrado con identificador: " + usernameOrEmail));

        // Paso 2: Transformar la entidad de dominio en un UserPrincipal inmutable compatible con PBAC.
        return UserPrincipal.create(user);
    }
}
