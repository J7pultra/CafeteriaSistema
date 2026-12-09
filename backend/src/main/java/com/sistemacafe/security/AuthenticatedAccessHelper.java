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
 * Utilidad compartida de seguridad para resolver la identidad autenticada actual y ejecutar
 * controles de autorización a nivel de objeto (validación anti-IDOR / Insecure Direct Object Reference).
 *
 * <p>Permite que los servicios de negocio verifiquen si el solicitante posee un permiso de personal
 * autorizado (staff, por ejemplo {@code ORDER_LIST} o {@code CUSTOMER_LIST}) o si es el propietario
 * legítimo del recurso consultado o modificado, bloqueando accesos horizontales entre clientes.
 */
public final class AuthenticatedAccessHelper {

    /**
     * Representación inmutable del usuario que realiza la petición actual.
     *
     * @param username nombre de usuario autenticado
     * @param email correo electrónico efectivo utilizado para contrastar propiedad de recursos
     * @param staff {@code true} si posee la autoridad administrativa o de personal especificada
     */
    public record CallerIdentity(String username, String email, boolean staff) {}

    /**
     * Constructor privado para impedir la instanciación de esta clase utilitaria.
     */
    private AuthenticatedAccessHelper() {
    }

    /**
     * Resuelve el usuario autenticado en {@link SecurityContextHolder} incluyendo su correo
     * electrónico y si posee la autoridad de personal indicada.
     *
     * @param userRepository repositorio de usuarios usado como respaldo cuando el principal no es {@link UserPrincipal}
     * @param staffAuthority nombre del permiso PBAC o rol que habilita acceso transversal de personal
     * @return {@link Optional} con la identidad resuelta, o vacío si no hay contexto autenticado (ej. llamadas internas)
     */
    public static Optional<CallerIdentity> resolveCaller(UserRepository userRepository, String staffAuthority) {
        // Paso 1: Obtener la autenticación activa y descartar invocaciones anónimas o sin sesión de seguridad.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }

        // Paso 2: Evaluar si el usuario posee la autoridad de staff que exime la restricción de propiedad individual.
        boolean isStaff = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> a.equals(staffAuthority));

        String username = auth.getName();
        String email = null;

        // Paso 3: Extraer username y email directamente desde UserPrincipal o resolverlos vía repositorio en tests/mocks.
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

        // Paso 4: Usar el propio username como respaldo cuando el identificador autenticado tiene formato de correo.
        if (email == null && username != null && username.contains("@")) {
            email = username;
        }

        return Optional.of(new CallerIdentity(username, email, isStaff));
    }

    /**
     * Verifica la regla anti-IDOR: permite la operación únicamente si no hay contexto web autenticado,
     * si el solicitante pertenece al personal autorizado ({@code staffAuthority}), o si su correo
     * coincide exactamente (sin distinción de mayúsculas) con el propietario del recurso destino.
     *
     * @param targetOwnerEmail correo electrónico del cliente propietario del recurso solicitado
     * @param staffAuthority autoridad PBAC que habilita el acceso a recursos de terceros
     * @param userRepository repositorio para resolver el correo cuando el principal no expone {@link UserPrincipal}
     * @param deniedMessage mensaje de error lanzado en {@link AccessDeniedException} si se detecta intento IDOR
     * @throws AccessDeniedException si un usuario no autorizado intenta acceder o mutar un recurso ajeno
     */
    public static void verifyOwnershipOrStaff(
            String targetOwnerEmail,
            String staffAuthority,
            UserRepository userRepository,
            String deniedMessage) {
        // Paso 1: Resolver la identidad actual; si no existe contexto autenticado (ej. procesos internos), continuar.
        Optional<CallerIdentity> callerOpt = resolveCaller(userRepository, staffAuthority);
        if (callerOpt.isEmpty()) {
            return;
        }

        // Paso 2: Permitir acceso inmediato cuando el actor dispone del permiso transversal de staff.
        CallerIdentity caller = callerOpt.get();
        if (caller.staff()) {
            return;
        }

        // Paso 3: Validar coincidencia estricta de propietario para bloquear escalamiento horizontal (IDOR).
        if (caller.email() == null || targetOwnerEmail == null
                || !caller.email().trim().equalsIgnoreCase(targetOwnerEmail.trim())) {
            throw new AccessDeniedException(deniedMessage);
        }
    }
}
