package com.sistemacafe.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Filtro servlet de máxima precedencia ({@link Ordered#HIGHEST_PRECEDENCE}) encargado de
 * asignar, validar o propagar el identificador de correlación {@code X-Correlation-Id}
 * a lo largo de todo el ciclo de vida de cada petición HTTP.
 *
 * <p>Almacena el identificador en el contexto de diagnóstico mapeado ({@link MDC}) bajo la
 * clave {@code traceId} para correlacionar automáticamente logs de aplicación, registros
 * de auditoría y cabeceras HTTP devueltas al cliente o al cliente MCP.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    /** Cabecera estándar principal para propagar el identificador de correlación extremo a extremo. */
    public static final String CORRELATION_HEADER = "X-Correlation-Id";

    /** Cabecera alternativa aceptada como respaldo para trazabilidad distribuida. */
    public static final String ALT_TRACE_HEADER = "X-Trace-Id";

    /** Clave empleada dentro de SLF4J {@link MDC} y consultada por {@code AuditLogServiceImpl}. */
    public static final String MDC_TRACE_ID_KEY = "traceId";

    /** Expresión regular estricta que previene inyección de logs o saltos de línea en cabeceras entrantes. */
    private static final Pattern SAFE_TRACE_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{4,64}$");

    /**
     * Establece el {@code traceId} en {@link MDC} y en la cabecera {@code X-Correlation-Id} de la respuesta,
     * garantizando su limpieza en el bloque {@code finally} para evitar contaminación entre hilos reutilizados.
     *
     * @param request petición HTTP entrante
     * @param response respuesta HTTP saliente
     * @param filterChain cadena restante de filtros servlet y Spring Security
     * @throws ServletException si ocurre un error en el procesamiento servlet
     * @throws IOException si ocurre un error de entrada/salida en la cadena de filtros
     */
    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        // Paso 1: Propagar el X-Correlation-Id entrante si es seguro, o generar un identificador corto aleatorio.
        String traceId = resolveOrGenerateTraceId(request);
        // Paso 2: Publicar el traceId en MDC (disponible en logs y auditoría) y reflejarlo en la respuesta HTTP.
        MDC.put(MDC_TRACE_ID_KEY, traceId);
        response.setHeader(CORRELATION_HEADER, traceId);

        try {
            // Paso 3: Continuar la ejecución de la cadena de filtros (incluyendo JwtAuthenticationFilter y controladores).
            filterChain.doFilter(request, response);
        } finally {
            // Paso 4: Limpiar obligatoriamente el ThreadLocal de MDC al finalizar la petición en el pool del servidor.
            MDC.remove(MDC_TRACE_ID_KEY);
        }
    }

    /**
     * Resuelve el identificador de trazabilidad desde las cabeceras entrantes validando su formato,
     * o genera uno nuevo de 16 caracteres hexadecimales a partir de un {@link UUID}.
     *
     * @param request petición HTTP entrante
     * @return identificador de correlación validado o recién generado
     */
    private String resolveOrGenerateTraceId(HttpServletRequest request) {
        // Paso 1: Intentar leer la cabecera principal X-Correlation-Id y, si está vacía, usar X-Trace-Id.
        String candidate = request.getHeader(CORRELATION_HEADER);
        if (!StringUtils.hasText(candidate)) {
            candidate = request.getHeader(ALT_TRACE_HEADER);
        }
        // Paso 2: Validar que la cabecera entrante cumpla con caracteres seguros y longitud acotada (anti log-forging).
        if (StringUtils.hasText(candidate)) {
            String trimmed = candidate.trim();
            if (SAFE_TRACE_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        // Paso 3: Generar un identificador compacto nuevo si no se recibió cabecera válida.
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
