package com.sistemacafe.service.impl;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.RoleRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.AuthResponseDto;
import com.sistemacafe.dto.LoginRequestDto;
import com.sistemacafe.dto.RefreshTokenRequestDto;
import com.sistemacafe.dto.RegisterRequestDto;
import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.InvalidTokenException;
import com.sistemacafe.security.CustomUserDetailsService;
import com.sistemacafe.security.JwtService;
import com.sistemacafe.security.UserPrincipal;
import com.sistemacafe.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Implementación de {@link AuthService} para autenticación JWT, registro de clientes y refresh tokens.
 */
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    /** Prefijo estándar HTTP para encabezados Authorization basados en portador JWT. */
    private static final String TOKEN_TYPE_BEARER = "Bearer";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final CustomUserDetailsService userDetailsService;

    /**
     * Autentica credenciales de usuario/correo contra Spring Security y emite par Access/Refresh Token JWT.
     *
     * @param loginRequest identificador (usuario o email) y contraseña en texto plano.
     * @return tokens JWT junto con roles y permisos efectivos del usuario autenticado.
     */
    @Override
    @Transactional
    public AuthResponseDto login(LoginRequestDto loginRequest) {
        try {
            // Paso 1: Delegar validación de contraseña BCrypt y estado de cuenta al AuthenticationManager
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            loginRequest.getUsernameOrEmail().trim(),
                            loginRequest.getPassword()));

            // Paso 2: Generar access token de corta duración y refresh token persistible
            UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();
            String accessToken = jwtService.generateToken(userPrincipal);
            String refreshToken = jwtService.generateRefreshToken(userPrincipal);

            // Paso 3: Construir respuesta combinando metadatos RBAC/PBAC del usuario
            return buildAuthResponse(
                    accessToken,
                    refreshToken,
                    userPrincipal);
        } catch (BadCredentialsException ex) {
            throw new BadCredentialsException("Credenciales inválidas: usuario o contraseña incorrectos.");
        }
    }

    /**
     * Registra una nueva cuenta con rol predeterminado {@code ROLE_CUSTOMER} e inicia su sesión automáticamente.
     *
     * @param registerRequest datos de registro del cliente (username, email, password).
     * @return respuesta de autenticación inicial con tokens JWT listos para operar.
     */
    @Override
    @Transactional
    public AuthResponseDto register(RegisterRequestDto registerRequest) {
        String username = registerRequest.getUsername().trim();
        String email = registerRequest.getEmail().toLowerCase().trim();

        // Paso 1: Verificar que ni el username ni el correo estén ocupados
        validateUniqueCredentials(username, email);

        // Paso 2: Asignar rol base ROLE_CUSTOMER y cifrar contraseña antes de guardar
        Role customerRole = resolveCustomerRole();
        Set<Role> userRoles = new HashSet<>();
        userRoles.add(customerRole);

        User user = User.builder()
                .username(username)
                .email(email)
                .password(passwordEncoder.encode(registerRequest.getPassword()))
                .enabled(true)
                .roles(userRoles)
                .build();

        // Paso 3: Persistir usuario y emitir par inicial de tokens JWT
        User savedUser = userRepository.save(user);
        UserPrincipal userPrincipal = UserPrincipal.create(savedUser);

        String accessToken = jwtService.generateToken(userPrincipal);
        String refreshToken = jwtService.generateRefreshToken(userPrincipal);

        return buildAuthResponse(
                accessToken,
                refreshToken,
                userPrincipal);
    }

    /**
     * Renueva el Access Token a partir de un Refresh Token vigente sin exigir nuevas credenciales.
     *
     * @param refreshRequest petición con el refresh token a validar.
     * @return nuevo Access Token conservando el refresh token y autoridades actualizadas.
     */
    @Override
    @Transactional(readOnly = true)
    public AuthResponseDto refreshToken(RefreshTokenRequestDto refreshRequest) {
        // Paso 1: Comprobar integridad y vigencia criptográfica del refresh token
        String refreshToken = refreshRequest.getRefreshToken();
        if (!jwtService.validateToken(refreshToken)) {
            throw new InvalidTokenException("El token de refresco proporcionado ha expirado o no es válido.");
        }

        // Paso 2: Recargar autoridades vigentes del usuario y emitir nuevo access token
        String username = jwtService.extractUsername(refreshToken);
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        String newAccessToken = jwtService.generateToken(userDetails);

        return buildAuthResponse(newAccessToken, refreshToken, userDetails);
    }

    /** Verifica unicidad de nombre de usuario y correo electrónico antes del registro. */
    private void validateUniqueCredentials(String username, String email) {
        if (userRepository.existsByUsername(username)) {
            throw new DuplicateResourceException(
                    "El nombre de usuario '" + username + "' ya se encuentra registrado.");
        }
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException(
                    "El correo electrónico '" + email + "' ya se encuentra registrado.");
        }
    }

    /** Obtiene o inicializa de forma idempotente el rol estándar {@link RoleType#ROLE_CUSTOMER}. */
    private Role resolveCustomerRole() {
        return roleRepository.findByName(RoleType.ROLE_CUSTOMER)
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name(RoleType.ROLE_CUSTOMER)
                        .description("Rol predeterminado de cliente")
                        .build()));
    }

    /**
     * Construye el {@link AuthResponseDto} separando roles (`ROLE_*`) y permisos granulares PBAC.
     */
    private AuthResponseDto buildAuthResponse(
            String accessToken,
            String refreshToken,
            UserDetails userDetails) {
        String email = "";
        List<String> roles;
        List<String> permissions;

        if (userDetails instanceof UserPrincipal principal) {
            email = principal.getEmail();
            roles = principal.getRoles();
            permissions = principal.getPermissions();
        } else {
            Collection<? extends GrantedAuthority> authorities = userDetails.getAuthorities();
            roles = authorities.stream()
                    .map(GrantedAuthority::getAuthority)
                    .filter(auth -> auth.startsWith("ROLE_"))
                    .sorted()
                    .collect(Collectors.toList());
            permissions = authorities.stream()
                    .map(GrantedAuthority::getAuthority)
                    .filter(auth -> !auth.startsWith("ROLE_"))
                    .sorted()
                    .collect(Collectors.toList());
        }

        return AuthResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .tokenType(TOKEN_TYPE_BEARER)
                .expiresInMs(jwtService.getJwtExpirationMs())
                .username(userDetails.getUsername())
                .email(email)
                .roles(roles)
                .permissions(permissions)
                .build();
    }
}
