package com.sistemacafe.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.exception.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;

/**
 * Punto de entrada de autenticación ({@link AuthenticationEntryPoint}) invocado por Spring Security
 * cuando una solicitud sin credenciales válidas (token ausente, expirado o malformado) intenta
 * acceder a un recurso protegido.
 *
 * <p>Evita redirecciones HTML de login y retorna directamente una respuesta JSON estructurada
 * con estado HTTP {@code 401 Unauthorized}, código {@code AUTH_UNAUTHORIZED} y el {@code traceId}
 * de correlación activo.
 */
@Component
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    /**
     * Inicializa un {@link ObjectMapper} dedicado para serializar el {@link ErrorResponse}
     * con marcas de tiempo en formato ISO-8601.
     */
    public JwtAuthenticationEntryPoint() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * Emite la respuesta HTTP 401 JSON cuando falla la autenticación o falta el token Bearer.
     *
     * @param request petición HTTP entrante sin autenticación válida
     * @param response respuesta HTTP saliente
     * @param authException excepción de autenticación reportada por la cadena de seguridad
     * @throws IOException si ocurre un error al escribir el cuerpo JSON de respuesta
     */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException authException) throws IOException {
        // Paso 1: Establecer estado HTTP 401 Unauthorized y cabecera Content-Type application/json.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);

        // Paso 2: Construir el sobre ErrorResponse incluyendo el traceId de correlación activo en MDC.
        ErrorResponse errorResponse = ErrorResponse.builder()
                .success(false)
                .status(HttpStatus.UNAUTHORIZED.value())
                .error(HttpStatus.UNAUTHORIZED.getReasonPhrase())
                .errorCode("AUTH_UNAUTHORIZED")
                .message("Acceso no autorizado: Se requiere token JWT válido para acceder a este recurso.")
                .path(request.getRequestURI())
                .traceId(ApiResponse.resolveTraceId())
                .timestamp(Instant.now())
                .build();

        // Paso 3: Serializar la carga de error directamente en el stream de respuesta servlet.
        objectMapper.writeValue(response.getOutputStream(), errorResponse);
    }
}
