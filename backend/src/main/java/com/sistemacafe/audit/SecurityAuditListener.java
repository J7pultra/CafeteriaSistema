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
 * Listener de eventos de Spring Security para auditar inicios de sesión exitosos y fallidos.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecurityAuditListener {

    private final AuditLogService auditLogService;

    @EventListener
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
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
            log.warn("No se pudo registrar auditoría LOGIN_SUCCESS para {}: {}", username, ex.getMessage());
        }
    }

    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        Authentication auth = event.getAuthentication();
        String username = auth != null && auth.getName() != null ? auth.getName() : "unknown";
        String reason = event.getException() != null ? event.getException().getClass().getSimpleName() : "AuthFailure";

        try {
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
            log.warn("No se pudo registrar auditoría LOGIN_FAILURE para {}: {}", username, ex.getMessage());
        }
    }
}
