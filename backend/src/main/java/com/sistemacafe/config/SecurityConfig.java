package com.sistemacafe.config;

import com.sistemacafe.security.CustomUserDetailsService;
import com.sistemacafe.security.JwtAccessDeniedHandler;
import com.sistemacafe.security.JwtAuthenticationEntryPoint;
import com.sistemacafe.security.JwtAuthenticationFilter;
import com.sistemacafe.security.JwtService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Configuración central de seguridad HTTP y seguridad por métodos ({@code @PreAuthorize})
 * basada en Spring Security 6 con arquitectura sin estado (stateless) mediante JWT.
 *
 * <p>Define:
 * <ul>
 *   <li>Cadena de filtros {@link SecurityFilterChain} sin sesiones HTTP y con CSRF deshabilitado.</li>
 *   <li>Manejo uniforme de errores 401 ({@link JwtAuthenticationEntryPoint}) y 403 ({@link JwtAccessDeniedHandler}).</li>
 *   <li>Inserción de {@link JwtAuthenticationFilter} previo al filtro estándar de usuario/contraseña.</li>
 *   <li>Política CORS exponiendo {@code X-Correlation-Id} para trazabilidad en frontend y clientes MCP.</li>
 *   <li>Codificador de contraseñas {@link BCryptPasswordEncoder} con factor de costo 12.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

    private final JwtService jwtService;
    private final CustomUserDetailsService userDetailsService;
    private final JwtAuthenticationEntryPoint authenticationEntryPoint;
    private final JwtAccessDeniedHandler accessDeniedHandler;

    /**
     * Inicializa la configuración de seguridad inyectando los componentes de tokens JWT
     * y los manejadores de respuestas de autenticación/autorización denegadas.
     *
     * @param jwtService servicio de firma, validación y extracción de claims JWT
     * @param userDetailsService cargador de detalles y autoridades PBAC del usuario
     * @param authenticationEntryPoint punto de entrada JSON para errores HTTP 401
     * @param accessDeniedHandler manejador JSON para errores HTTP 403
     */
    public SecurityConfig(
            JwtService jwtService,
            CustomUserDetailsService userDetailsService,
            JwtAuthenticationEntryPoint authenticationEntryPoint,
            JwtAccessDeniedHandler accessDeniedHandler) {
        this.jwtService = jwtService;
        this.userDetailsService = userDetailsService;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    /**
     * Registra el filtro JWT encargado de validar cabeceras {@code Authorization: Bearer} en cada solicitud.
     *
     * @return instancia de {@link JwtAuthenticationFilter}
     */
    @Bean
    public JwtAuthenticationFilter jwtAuthenticationFilter() {
        return new JwtAuthenticationFilter(jwtService, userDetailsService);
    }

    /** Rutas públicas exentas de autenticación JWT (auth, observabilidad, OpenAPI y consola H2 local). */
    private static final String[] PUBLIC_WHITELIST = {
            "/api/v1/auth/**",
            "/actuator/**",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/h2-console/**",
            "/error"
    };

    /**
     * Construye la cadena principal de filtros de seguridad HTTP para la API REST.
     *
     * @param http constructor fluido {@link HttpSecurity}
     * @param jwtAuthenticationFilter filtro de validación de tokens JWT
     * @return cadena {@link SecurityFilterChain} compilada
     * @throws Exception si ocurre un error al ensamblar la configuración de seguridad
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtAuthenticationFilter) throws Exception {
        http
                // Paso 1: Deshabilitar CSRF para APIs REST sin estado autenticadas por JWT y habilitar CORS.
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                // Paso 2: Enrutar excepciones de autenticación (401) y autorización (403) a respuestas JSON estandarizadas.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                // Paso 3: Configurar política STATELESS para impedir creación o uso de sesiones JSESSIONID.
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                // Paso 4: Ajustar cabeceras de seguridad (permitir H2 Console en mismo origen y activar HSTS).
                .headers(headers -> headers
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin) // Soporte H2 Console
                        .contentTypeOptions(HeadersConfigurer.ContentTypeOptionsConfig::disable)
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31536000)
                        )
                )
                // Paso 5: Declarar reglas de acceso por ruta; el grano fino PBAC/anti-IDOR se aplica en controladores con @PreAuthorize.
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_WHITELIST).permitAll()
                        // Permitir lectura pública del catálogo de café
                        .requestMatchers(HttpMethod.GET, "/api/v1/products/**").permitAll()
                        .anyRequest().authenticated()
                );

        // Paso 6: Ejecutar el filtro JWT antes de UsernamePasswordAuthenticationFilter para poblar el SecurityContext.
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * Provee el codificador criptográfico de contraseñas usando BCrypt con factor de trabajo 12.
     *
     * @return instancia de {@link BCryptPasswordEncoder}
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Expone el {@link AuthenticationManager} configurado por Spring Boot para autenticar credenciales
     * en el flujo de inicio de sesión.
     *
     * @param config configuración de autenticación de Spring Security
     * @return gestor de autenticación activo
     * @throws Exception si no es posible obtener el gestor desde la configuración
     */
    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    /**
     * Define la política CORS de la API habilitando métodos REST, cabeceras de autorización y
     * propagación/exposición de cabeceras de correlación ({@code X-Correlation-Id}).
     *
     * @return fuente de configuración CORS aplicada a todos los endpoints ({@code /**})
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        // Paso 1: Configurar orígenes, verbos HTTP y cabeceras permitidas incluyendo X-Correlation-Id y X-Trace-Id.
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of("*"));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type", "X-Requested-With", "Accept", "X-Correlation-Id", "X-Trace-Id"));
        // Paso 2: Exponer Authorization y X-Correlation-Id al navegador para lectura en cliente web.
        configuration.setExposedHeaders(Arrays.asList("Authorization", "X-Correlation-Id"));
        configuration.setMaxAge(3600L);

        // Paso 3: Registrar la configuración CORS de forma global sobre todas las rutas API.
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
