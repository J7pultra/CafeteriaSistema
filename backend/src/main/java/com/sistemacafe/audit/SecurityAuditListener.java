package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Oyente de eventos de aplicación de Spring Security encargado de registrar automáticamente
 * en auditoría los intentos de autenticación exitosos y fallidos.
 *
 * <p>Permite desacoplar el registro forense de accesos ({@code LOGIN_SUCCESS} y {@code LOGIN_FAILURE})
 * del flujo de autenticación de {@code AuthServiceImpl}, capturando eventos emitidos por
 * {@link org.springframework.security.authentication.AuthenticationManager}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecurityAuditListener {

    private final AuditLogService auditLogService;

    /**
     * Escucha eventos {@link AuthenticationSuccessEvent} y persiste un registro de auditoría
     * con tipo {@link AuditActionType#LOGIN_SUCCESS}.
     *
     * @param event evento publicado por Spring Security tras validar credenciales exitosamente
     */
    @EventListener
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
        // Paso 1: Extraer nombre de usuario y resumen de roles (prefijo ROLE_) desde el objeto Authentication.
        Authentication auth = event.getAuthentication();
        String username = auth != null ? auth.getName() : "unknown";
        String roles = auth != null
                ? auth.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .filter(a -> a.startsWith("ROLE_"))
                        .sorted()
                        .collect(Collectors.joining(","))
                : "AUTHENTICATED";

        try {
            // Paso 2: Registrar el evento LOGIN_SUCCESS en auditoría sin exponer credenciales ni tokens.
            auditLogService.recordEvent(AuditEventCommand.builder()
                    .actorUsername(username)
                    .actorRole(roles)
                    .actionType(AuditActionType.LOGIN_SUCCESS)
                    .entityName("Authentication")
                    .newState(Map.of("outcome", "SUCCESS", "username", username))
                    .httpStatus(200)
                    .details("Inicio de sesión exitoso")
                    .build());
        } catch (Exception ex) {
            // Paso 3: Aislar fallos del subsistema de auditoría para no bloquear el inicio de sesión válido.
            log.warn("No se pudo registrar auditoría LOGIN_SUCCESS para {}: {}", username, ex.getMessage());
        }
    }

    /**
     * Escucha eventos {@link AbstractAuthenticationFailureEvent} y registra un evento de auditoría
     * con tipo {@link AuditActionType#LOGIN_FAILURE} y código HTTP {@code 401}.
     *
     * @param event evento de fallo de autenticación publicado por Spring Security
     */
    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        // Paso 1: Extraer el usuario intentado y la clase de excepción (sin incluir la contraseña enviada).
        Authentication auth = event.getAuthentication();
        String username = auth != null && auth.getName() != null ? auth.getName() : "unknown";
        String reason = event.getException() != null ? event.getException().getClass().getSimpleName() : "AuthFailure";

        try {
            // Paso 2: Persistir el evento LOGIN_FAILURE con el motivo técnico del rechazo.
            auditLogService.recordEvent(AuditEventCommand.builder()
                    .actorUsername(username)
                    .actorRole("ANONYMOUS")
                    .actionType(AuditActionType.LOGIN_FAILURE)
                    .entityName("Authentication")
                    .newState(Map.of("outcome", "FAILURE", "username", username, "reason", reason))
                    .httpStatus(401)
                    .details("Intento de inicio de sesión fallido (" + reason + ")")
                    .build());
        } catch (Exception ex) {
            // Paso 3: Evitar que un fallo de auditoría enmascare la respuesta HTTP 401 hacia el cliente.
            log.warn("No se pudo registrar auditoría LOGIN_FAILURE para {}: {}", username, ex.getMessage());
        }
    }
}
