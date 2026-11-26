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
 * Filtro de alta precedencia que asigna o propaga {@code X-Correlation-Id} en MDC ({@code traceId}) y en la respuesta HTTP.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String ALT_TRACE_HEADER = "X-Trace-Id";
    public static final String MDC_TRACE_ID_KEY = "traceId";

    private static final Pattern SAFE_TRACE_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{4,64}$");

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        String traceId = resolveOrGenerateTraceId(request);
        MDC.put(MDC_TRACE_ID_KEY, traceId);
        response.setHeader(CORRELATION_HEADER, traceId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_TRACE_ID_KEY);
        }
    }

    private String resolveOrGenerateTraceId(HttpServletRequest request) {
        String candidate = request.getHeader(CORRELATION_HEADER);
        if (!StringUtils.hasText(candidate)) {
            candidate = request.getHeader(ALT_TRACE_HEADER);
        }
        if (StringUtils.hasText(candidate)) {
            String trimmed = candidate.trim();
            if (SAFE_TRACE_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
