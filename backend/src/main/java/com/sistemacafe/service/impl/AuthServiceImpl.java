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

    private static final String TOKEN_TYPE_BEARER = "Bearer";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final CustomUserDetailsService userDetailsService;

    @Override
    @Transactional
    public AuthResponseDto login(LoginRequestDto loginRequest) {
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(
                            loginRequest.getUsernameOrEmail().trim(),
                            loginRequest.getPassword()));

            UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();
            String accessToken = jwtService.generateToken(userPrincipal);
            String refreshToken = jwtService.generateRefreshToken(userPrincipal);

            return buildAuthResponse(
                    accessToken,
                    refreshToken,
                    userPrincipal);
        } catch (BadCredentialsException ex) {
            throw new BadCredentialsException("Credenciales inválidas: usuario o contraseña incorrectos.");
        }
    }

    @Override
    @Transactional
    public AuthResponseDto register(RegisterRequestDto registerRequest) {
        String username = registerRequest.getUsername().trim();
        String email = registerRequest.getEmail().toLowerCase().trim();

        validateUniqueCredentials(username, email);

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

        User savedUser = userRepository.save(user);
        UserPrincipal userPrincipal = UserPrincipal.create(savedUser);

        String accessToken = jwtService.generateToken(userPrincipal);
        String refreshToken = jwtService.generateRefreshToken(userPrincipal);

        return buildAuthResponse(
                accessToken,
                refreshToken,
                userPrincipal);
    }

    @Override
    @Transactional(readOnly = true)
    public AuthResponseDto refreshToken(RefreshTokenRequestDto refreshRequest) {
        String refreshToken = refreshRequest.getRefreshToken();
        if (!jwtService.validateToken(refreshToken)) {
            throw new InvalidTokenException("El token de refresco proporcionado ha expirado o no es válido.");
        }

        String username = jwtService.extractUsername(refreshToken);
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        String newAccessToken = jwtService.generateToken(userDetails);

        return buildAuthResponse(newAccessToken, refreshToken, userDetails);
    }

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

    private Role resolveCustomerRole() {
        return roleRepository.findByName(RoleType.ROLE_CUSTOMER)
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name(RoleType.ROLE_CUSTOMER)
                        .description("Rol predeterminado de cliente")
                        .build()));
    }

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
