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
 * Componente encargado de extraer metadatos del contexto HTTP actual ({@link RequestContextHolder})
 * y de la identidad autenticada en Spring Security ({@link SecurityContextHolder}) para enriquecer
 * cada registro de auditoría con trazabilidad de origen y actor.
 *
 * <p>Contempla ejecuciones fuera de hilo HTTP (tareas programadas, inicializadores o pruebas unitarias),
 * normaliza cabeceras de proxy inverso ({@code X-Forwarded-For}) y aplica truncamiento estricto para
 * ajustarse a las longitudes máximas definidas en base de datos.
 */
@Component
public class AuditRequestMetadataResolver {

    /** Longitud máxima admitida para la cabecera {@code User-Agent} en almacenamiento. */
    private static final int MAX_USER_AGENT_LENGTH = 255;

    /** Longitud máxima admitida para direcciones IPv4/IPv6 en almacenamiento. */
    private static final int MAX_IP_LENGTH = 64;

    /**
     * Resuelve los metadatos de la petición HTTP asociada al hilo en curso.
     *
     * @return metadatos de red y endpoint actuales, o un valor de respaldo con IP {@code "system"}
     *         cuando la ejecución ocurre fuera de un contexto web servlet
     */
    public RequestMetadata resolveCurrentRequest() {
        // Paso 1: Consultar atributos servlet vinculados al ThreadLocal de Spring Web.
        ServletRequestAttributes attributes = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra
                ? sra
                : null;
        // Paso 2: Retornar metadatos de sistema si se invoca desde procesos internos sin request HTTP.
        if (attributes == null) {
            return new RequestMetadata("system", null, null, null);
        }
        // Paso 3: Delegar la extracción segura de cabeceras y URI sobre la petición activa.
        HttpServletRequest request = attributes.getRequest();
        return extractFromRequest(request);
    }

    /**
     * Extrae IP del cliente, agente de usuario, método HTTP y ruta desde un {@link HttpServletRequest}.
     *
     * @param request petición HTTP servlet entrante, posiblemente nula
     * @return instancia inmutable de {@link RequestMetadata} con valores truncados a límites seguros
     */
    public RequestMetadata extractFromRequest(HttpServletRequest request) {
        // Paso 1: Validar presencia de request para evitar NullPointerException en llamadas programáticas.
        if (request == null) {
            return new RequestMetadata("system", null, null, null);
        }
        // Paso 2: Resolver IP real considerando proxies inversos y acotar longitudes de campos HTTP.
        String ipAddress = resolveClientIp(request);
        String userAgent = truncate(request.getHeader("User-Agent"), MAX_USER_AGENT_LENGTH);
        return new RequestMetadata(
                ipAddress,
                userAgent,
                request.getMethod(),
                truncate(request.getRequestURI(), 255)
        );
    }

    /**
     * Resuelve el nombre de usuario y el resumen de roles del actor actualmente autenticado
     * en el {@link SecurityContextHolder}.
     *
     * @return metadatos del actor autenticado, o {@code ("anonymous", "ANONYMOUS")} si no hay sesión válida
     */
    public ActorMetadata resolveCurrentActor() {
        // Paso 1: Recuperar el objeto Authentication del contexto de seguridad del hilo actual.
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            return new ActorMetadata("anonymous", "ANONYMOUS");
        }
        // Paso 2: Filtrar únicamente las autoridades de rol (prefijo ROLE_) para resumir el perfil del actor.
        String roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(auth -> auth.startsWith("ROLE_"))
                .sorted()
                .collect(Collectors.joining(","));
        // Paso 3: Asignar etiqueta genérica si el principal está autenticado sin roles explícitos.
        if (!StringUtils.hasText(roles)) {
            roles = "AUTHENTICATED";
        }
        return new ActorMetadata(authentication.getName(), truncate(roles, 150));
    }

    /**
     * Determina la dirección IP efectiva del cliente inspeccionando {@code X-Forwarded-For}
     * antes de recurrir a {@link HttpServletRequest#getRemoteAddr()}.
     *
     * @param request petición HTTP activa
     * @return primera IP válida de la cadena de reenvío o IP remota directa, truncada a 64 caracteres
     */
    private String resolveClientIp(HttpServletRequest request) {
        // Paso 1: Priorizar el primer salto de X-Forwarded-For (IP original detrás de Nginx/balanceador).
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            String firstIp = forwarded.split(",")[0].trim();
            return truncate(firstIp, MAX_IP_LENGTH);
        }
        // Paso 2: Utilizar la dirección remota del socket si no existe cabecera de reenvío.
        return truncate(request.getRemoteAddr(), MAX_IP_LENGTH);
    }

    /**
     * Recorta cadenas que superan la longitud máxima permitida en columnas de base de datos.
     *
     * @param value texto original
     * @param maxLength longitud máxima permitida
     * @return texto original o subcadena truncada, o {@code null} si la entrada era nula
     */
    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    /**
     * Proyección inmutable de los metadatos de red y enrutamiento HTTP asociados a un evento auditado.
     *
     * @param ipAddress dirección IP del cliente o {@code "system"}
     * @param userAgent cabecera {@code User-Agent} del cliente
     * @param httpMethod verbo HTTP ejecutado
     * @param endpoint ruta URI solicitada
     */
    public record RequestMetadata(String ipAddress, String userAgent, String httpMethod, String endpoint) {
    }

    /**
     * Proyección inmutable de la identidad y roles efectivos del usuario que ejecutó la acción.
     *
     * @param username nombre de usuario autenticado o {@code "anonymous"}
     * @param roleSummary lista ordenada de roles separados por comas
     */
    public record ActorMetadata(String username, String roleSummary) {
    }
}
