package com.sistemacafe.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Servicio criptográfico responsable de emitir, firmar, parsear y validar tokens JWT
 * (access token y refresh token) mediante algoritmo HMAC-SHA256 ({@code HS256}).
 *
 * <p>Los tokens de acceso incluyen claims estructurados con {@code roles} y {@code permissions}
 * para inspección en clientes frontend/MCP, manteniendo siempre la verificación autoritativa
 * de permisos en servidor a través de {@link CustomUserDetailsService} y {@link UserPrincipal}.
 */
@Service
public class JwtService {

    /** Clave secreta HMAC configurada en formato hexadecimal o Base64 mediante {@code jwt.secret}. */
    @Value("${jwt.secret}")
    private String secretKey;

    /** Tiempo de vida en milisegundos para los tokens de acceso (access tokens). */
    @Value("${jwt.expiration-ms}")
    private long jwtExpirationMs;

    /** Tiempo de vida en milisegundos para los tokens de renovación (refresh tokens). */
    @Value("${jwt.refresh-expiration-ms}")
    private long refreshExpirationMs;

    /**
     * Genera un access token JWT firmado para el usuario autenticado, incrustando sus listas
     * de {@code roles} y {@code permissions} como claims personalizados.
     *
     * @param userDetails principal autenticado del usuario
     * @return cadena JWT compacta lista para enviarse en {@code Authorization: Bearer}
     */
    public String generateToken(UserDetails userDetails) {
        // Paso 1: Construir el mapa de claims adicionales diferenciando roles (ROLE_*) y permisos granulares PBAC.
        Map<String, Object> extraClaims = new HashMap<>();
        if (userDetails instanceof UserPrincipal principal) {
            extraClaims.put("roles", principal.getRoles());
            extraClaims.put("permissions", principal.getPermissions());
        } else {
            List<String> authorities = userDetails.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .collect(Collectors.toList());
            List<String> roles = authorities.stream()
                    .filter(auth -> auth.startsWith("ROLE_"))
                    .collect(Collectors.toList());
            List<String> permissions = authorities.stream()
                    .filter(auth -> !auth.startsWith("ROLE_"))
                    .collect(Collectors.toList());
            extraClaims.put("roles", roles.isEmpty() ? authorities : roles);
            extraClaims.put("permissions", permissions);
        }

        // Paso 2: Firmar el token con la vigencia configurada para access tokens.
        return buildToken(extraClaims, userDetails.getUsername(), jwtExpirationMs);
    }

    /**
     * Genera un refresh token minimalista sin claims de permisos para renovar sesiones expiradas.
     *
     * @param userDetails principal del usuario propietario de la sesión
     * @return refresh token JWT firmado con vigencia extendida
     */
    public String generateRefreshToken(UserDetails userDetails) {
        return buildToken(new HashMap<>(), userDetails.getUsername(), refreshExpirationMs);
    }

    /**
     * Construye y firma criptográficamente un token JWT con algoritmo HS256.
     *
     * @param extraClaims mapa de claims personalizados
     * @param subject identificador principal del usuario ({@code sub})
     * @param expiration duración en milisegundos a partir del instante actual
     * @return token JWT serializado en formato JWS compacto
     */
    private String buildToken(Map<String, Object> extraClaims, String subject, long expiration) {
        // Ensamblar cabecera, claims estándar (sub, iat, exp) y firma HMAC-SHA256.
        return Jwts.builder()
                .claims(extraClaims)
                .subject(subject)
                .issuedAt(new Date(System.currentTimeMillis()))
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getSigningKey(), Jwts.SIG.HS256)
                .compact();
    }

    /**
     * Extrae el nombre de usuario ({@code sub}) desde el payload de un token JWT verificado.
     *
     * @param token cadena JWT compacta
     * @return subject contenido en el token
     */
    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    /**
     * Extrae un claim arbitrario aplicando una función resolutora sobre todos los claims verificados.
     *
     * @param token cadena JWT compacta
     * @param claimsResolver función extractora sobre {@link Claims}
     * @param <T> tipo del claim esperado
     * @return valor extraído del claim
     */
    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    /**
     * Comprueba que el token tenga firma válida, no esté expirado y pertenezca al {@link UserDetails} cargado.
     *
     * @param token cadena JWT compacta
     * @param userDetails detalles del usuario consultado en base de datos
     * @return {@code true} si el token es auténtico, vigente y coincide en username
     */
    public boolean isTokenValid(String token, UserDetails userDetails) {
        try {
            // Verificar coincidencia del subject con el usuario cargado y que la fecha exp sea futura.
            final String username = extractUsername(token);
            return (username.equals(userDetails.getUsername())) && !isTokenExpired(token);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Verifica de manera autónoma la firma criptográfica y vigencia temporal de un token (ej. refresh token).
     *
     * @param token cadena JWT a validar
     * @return {@code true} si la firma es válida y el token no ha expirado
     */
    public boolean validateToken(String token) {
        try {
            extractAllClaims(token);
            return !isTokenExpired(token);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Determina si la fecha de expiración del token es anterior al instante actual.
     *
     * @param token cadena JWT compacta
     * @return {@code true} si el token ya expiró
     */
    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    /**
     * Obtiene la fecha de expiración ({@code exp}) declarada en el token.
     *
     * @param token cadena JWT compacta
     * @return instante {@link Date} de expiración
     */
    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    /**
     * Parsea el JWS y valida su firma usando la clave simétrica configurada antes de devolver los claims.
     *
     * @param token cadena JWT compacta
     * @return conjunto de {@link Claims} verificados
     */
    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * Decodifica la clave secreta configurada soportando tanto cadenas hexadecimales como Base64
     * y construye una clave simétrica {@link SecretKey} apta para HMAC-SHA.
     *
     * @return clave criptográfica {@link SecretKey}
     */
    private SecretKey getSigningKey() {
        byte[] keyBytes;
        // Paso 1: Detectar si la clave secreta está expresada en hexadecimal puro de longitud par.
        if (secretKey.matches("^[0-9a-fA-F]+$") && secretKey.length() % 2 == 0) {
            keyBytes = java.util.HexFormat.of().parseHex(secretKey);
        } else {
            // Paso 2: En otro caso, decodificar como Base64 estándar.
            keyBytes = Decoders.BASE64.decode(secretKey);
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    /**
     * Expone la duración configurada de los access tokens en milisegundos para informarla en respuestas de login.
     *
     * @return tiempo de expiración de access token en milisegundos
     */
    public long getJwtExpirationMs() {
        return jwtExpirationMs;
    }
}
