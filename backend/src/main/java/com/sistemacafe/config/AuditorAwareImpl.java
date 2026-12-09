package com.sistemacafe.config;

import org.springframework.data.domain.AuditorAware;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * Implementación de {@link AuditorAware} que resuelve el usuario autenticado actual desde el
 * contexto de Spring Security ({@link SecurityContextHolder}) para poblar automáticamente los
 * campos de auditoría JPA ({@code createdBy} y {@code lastModifiedBy}).
 *
 * <p>Cuando una entidad se persiste durante el arranque del sistema ({@code DataInitializer}),
 * pruebas o flujos anónimos (como registro de clientes), devuelve el identificador de respaldo
 * {@code "SYSTEM"} evitando valores nulos en columnas auditables.
 */
public class AuditorAwareImpl implements AuditorAware<String> {

    /** Identificador de respaldo utilizado cuando no existe un usuario autenticado en el hilo actual. */
    private static final String DEFAULT_AUDITOR = "SYSTEM";

    /**
     * Obtiene el nombre de usuario del principal autenticado en la petición actual.
     *
     * @return {@link Optional} con el {@code username} activo o {@code "SYSTEM"} si el contexto
     *         corresponde a un proceso interno o sesión anónima
     */
    @Override
    @NonNull
    public Optional<String> getCurrentAuditor() {
        // Paso 1: Recuperar la autenticación vigente en el ThreadLocal de Spring Security.
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        // Paso 2: Si no hay autenticación válida o corresponde a un token anónimo, asignar auditor de sistema.
        if (authentication == null ||
                !authentication.isAuthenticated() ||
                authentication instanceof AnonymousAuthenticationToken) {
            return Optional.of(DEFAULT_AUDITOR);
        }

        // Paso 3: Retornar el nombre del usuario autenticado con respaldo seguro en caso de nombre nulo.
        return Optional.ofNullable(authentication.getName()).or(() -> Optional.of(DEFAULT_AUDITOR));
    }
}
