package com.sistemacafe.security;

import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * Utilidad compartida para resolver la identidad autenticada actual y aplicar validación anti-IDOR.
 */
public final class AuthenticatedAccessHelper {

    public record CallerIdentity(String username, String email, boolean staff) {}

    private AuthenticatedAccessHelper() {
    }

    /**
     * Resuelve el usuario autenticado en {@link SecurityContextHolder} o retorna vacío si no hay contexto activo.
     */
    public static Optional<CallerIdentity> resolveCaller(UserRepository userRepository, String staffAuthority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }

        boolean isStaff = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> a.equals(staffAuthority));

        String username = auth.getName();
        String email = null;

        Object principal = auth.getPrincipal();
        if (principal instanceof UserPrincipal userPrincipal) {
            username = userPrincipal.getUsername();
            email = userPrincipal.getEmail();
        } else if (userRepository != null && username != null) {
            Optional<User> userOpt = userRepository.findByUsername(username);
            if (userOpt.isPresent()) {
                email = userOpt.get().getEmail();
                username = userOpt.get().getUsername();
            }
        }

        if (email == null && username != null && username.contains("@")) {
            email = username;
        }

        return Optional.of(new CallerIdentity(username, email, isStaff));
    }

    /**
     * Verifica que el solicitante pertenezca al personal autorizado o sea el propietario legítimo del recurso.
     */
    public static void verifyOwnershipOrStaff(
            String targetOwnerEmail,
            String staffAuthority,
            UserRepository userRepository,
            String deniedMessage) {
        Optional<CallerIdentity> callerOpt = resolveCaller(userRepository, staffAuthority);
        if (callerOpt.isEmpty()) {
            return;
        }

        CallerIdentity caller = callerOpt.get();
        if (caller.staff()) {
            return;
        }

        if (caller.email() == null || targetOwnerEmail == null
                || !caller.email().trim().equalsIgnoreCase(targetOwnerEmail.trim())) {
            throw new AccessDeniedException(deniedMessage);
        }
    }
}
