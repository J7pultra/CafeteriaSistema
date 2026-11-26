package com.sistemacafe.audit;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.stream.Collectors;

/**
 * Extrae metadatos del contexto HTTP y de seguridad activos para enriquecer los eventos de auditoría.
 */
@Component
public class AuditRequestMetadataResolver {

    private static final int MAX_USER_AGENT_LENGTH = 255;
    private static final int MAX_IP_LENGTH = 64;

    public RequestMetadata resolveCurrentRequest() {
        ServletRequestAttributes attributes = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra
                ? sra
                : null;
        if (attributes == null) {
            return new RequestMetadata("system", null, null, null);
        }
        HttpServletRequest request = attributes.getRequest();
        return extractFromRequest(request);
    }

    public RequestMetadata extractFromRequest(HttpServletRequest request) {
        if (request == null) {
            return new RequestMetadata("system", null, null, null);
        }
        String ipAddress = resolveClientIp(request);
        String userAgent = truncate(request.getHeader("User-Agent"), MAX_USER_AGENT_LENGTH);
        return new RequestMetadata(
                ipAddress,
                userAgent,
                request.getMethod(),
                truncate(request.getRequestURI(), 255)
        );
    }

    public ActorMetadata resolveCurrentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            return new ActorMetadata("anonymous", "ANONYMOUS");
        }
        String roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(auth -> auth.startsWith("ROLE_"))
                .sorted()
                .collect(Collectors.joining(","));
        if (!StringUtils.hasText(roles)) {
            roles = "AUTHENTICATED";
        }
        return new ActorMetadata(authentication.getName(), truncate(roles, 150));
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            String firstIp = forwarded.split(",")[0].trim();
            return truncate(firstIp, MAX_IP_LENGTH);
        }
        return truncate(request.getRemoteAddr(), MAX_IP_LENGTH);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    public record RequestMetadata(String ipAddress, String userAgent, String httpMethod, String endpoint) {
    }

    public record ActorMetadata(String username, String roleSummary) {
    }
}
