package com.sistemacafe.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Filtro de autenticación JWT ejecutado una única vez por petición ({@link OncePerRequestFilter})
 * antes de {@code UsernamePasswordAuthenticationFilter} dentro de {@code SecurityConfig}.
 *
 * <p>Responsabilidades:
 * <ol>
 *   <li>Inspeccionar la cabecera HTTP {@code Authorization} buscando el esquema {@code Bearer}.</li>
 *   <li>Extraer y verificar criptográficamente el token JWT mediante {@link JwtService}.</li>
 *   <li>Cargar el {@link UserDetails} con sus roles y permisos PBAC desde {@link UserDetailsService}.</li>
 *   <li>Poblar el {@link SecurityContextHolder} para que {@code @PreAuthorize} y auditoría conozcan al actor.</li>
 * </ol>
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    /** Nombre estándar de la cabecera HTTP portadora del token de acceso. */
    private static final String AUTHORIZATION_HEADER = "Authorization";

    /** Prefijo obligatorio del esquema Bearer según RFC 6750. */
    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * Valida el token Bearer de la petición entrante y establece la identidad autenticada en el
     * contexto de seguridad cuando el token es íntegro y vigente.
     *
     * @param request petición HTTP entrante
     * @param response respuesta HTTP saliente
     * @param filterChain cadena restante de filtros servlet/Spring Security
     * @throws ServletException si ocurre una falla en los filtros posteriores
     * @throws IOException si ocurre un error de entrada/salida durante el filtrado
     */
    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        // Paso 1: Leer la cabecera Authorization y omitir validación JWT si no usa el prefijo Bearer.
        final String authHeader = request.getHeader(AUTHORIZATION_HEADER);

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            // Las rutas públicas continuarán normalmente y las protegidas serán interceptadas por JwtAuthenticationEntryPoint.
            filterChain.doFilter(request, response);
            return;
        }

        // Paso 2: Aislar el token JWT compacto removiendo el prefijo "Bearer ".
        final String jwt = authHeader.substring(BEARER_PREFIX.length());

        try {
            // Paso 3: Extraer el subject (username) verificando firma HMAC y formato del token.
            final String username = jwtService.extractUsername(jwt);

            // Paso 4: Cargar detalles del usuario desde BD únicamente si aún no hay autenticación en el hilo.
            if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                UserDetails userDetails = this.userDetailsService.loadUserByUsername(username);

                // Paso 5: Confirmar validez (coincidencia de subject y vigencia temporal) y registrar token en SecurityContext.
                if (jwtService.isTokenValid(jwt, userDetails)) {
                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            userDetails,
                            null,
                            userDetails.getAuthorities()
                    );
                    authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            }
        } catch (Exception ex) {
            // Paso 6: Ante token expirado, manipulado o usuario inexistente, limpiar el contexto para delegar en 401.
            SecurityContextHolder.clearContext();
        }

        // Paso 7: Delegar la petición al resto de filtros y controladores de la aplicación.
        filterChain.doFilter(request, response);
    }
}
