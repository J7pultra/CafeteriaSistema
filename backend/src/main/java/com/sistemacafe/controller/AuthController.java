package com.sistemacafe.controller;

import com.sistemacafe.dto.AuthResponseDto;
import com.sistemacafe.dto.LoginRequestDto;
import com.sistemacafe.dto.RefreshTokenRequestDto;
import com.sistemacafe.dto.RegisterRequestDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controlador REST público encargado de los flujos de autenticación sin estado basados en JWT:
 * inicio de sesión ({@code /login}), autoregistro de clientes ({@code /register}) y renovación de
 * access tokens ({@code /refresh}).
 *
 * <p>La ruta base {@code /api/v1/auth/**} forma parte de la lista blanca pública configurada en
 * {@code SecurityConfig} para permitir obtener credenciales iniciales antes de portar un JWT.
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Autenticación", description = "Endpoints para registro, inicio de sesión y renovación de tokens JWT")
public class AuthController {

    private final AuthService authService;

    /**
     * Autentica credenciales (username o correo y contraseña) y emite el par de tokens JWT
     * junto con el resumen de roles y permisos PBAC del usuario.
     *
     * @param loginRequest DTO validado con identificador de acceso y contraseña en claro sobre TLS
     * @return respuesta HTTP 200 OK con {@link AuthResponseDto} (access token, refresh token y expiración)
     */
    @PostMapping("/login")
    @Operation(summary = "Iniciar sesión", description = "Autentica credenciales de usuario y genera par de tokens (Access y Refresh JWT)")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Autenticación exitosa"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Petición inválida o formato incorrecto"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Credenciales incorrectas")
    })
    public ResponseEntity<ApiResponse<AuthResponseDto>> login(@Valid @RequestBody LoginRequestDto loginRequest) {
        // Delegar autenticación contra AuthenticationManager y emisión de tokens JWT a AuthService.
        return ResponseEntity.ok(ApiResponse.ok("Inicio de sesión exitoso", authService.login(loginRequest)));
    }

    /**
     * Registra una nueva cuenta de usuario con rol exclusivo de cliente ({@code ROLE_CUSTOMER}),
     * contraseña cifrada con BCrypt y creación sincronizada de su perfil de fidelización cuando aplica.
     *
     * @param registerRequest DTO validado con username, email, contraseña y datos opcionales de cliente
     * @return respuesta HTTP 201 Created con los tokens JWT iniciales de sesión
     */
    @PostMapping("/register")
    @Operation(summary = "Registrar nuevo usuario", description = "Crea una nueva cuenta de usuario con contraseñas cifradas en BCrypt y asignación de rol cliente")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Usuario registrado y autenticado exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Error de validación de campos"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Conflicto por nombre de usuario o correo existente")
    })
    public ResponseEntity<ApiResponse<AuthResponseDto>> register(@Valid @RequestBody RegisterRequestDto registerRequest) {
        // Paso 1: Ejecutar alta atómica de User + Customer en AuthService y generar JWT inicial.
        // Paso 2: Devolver código HTTP 201 Created dentro del sobre uniforme ApiResponse.
        return new ResponseEntity<>(
                ApiResponse.created("Usuario registrado exitosamente", authService.register(registerRequest)),
                HttpStatus.CREATED
        );
    }

    /**
     * Emite un nuevo access token JWT a partir de un refresh token vigente y criptográficamente válido.
     *
     * @param refreshRequest DTO validado que transporta el {@code refreshToken}
     * @return respuesta HTTP 200 OK con el nuevo par de acceso renovado
     */
    @PostMapping("/refresh")
    @Operation(summary = "Renovar token de acceso", description = "Emite un nuevo Access Token a partir de un Refresh Token vigente")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Token renovado con éxito"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Refresh token expirado o inválido")
    })
    public ResponseEntity<ApiResponse<AuthResponseDto>> refreshToken(@Valid @RequestBody RefreshTokenRequestDto refreshRequest) {
        // Verificar firma/vigencia del refresh token y reemitir credenciales JWT actualizadas.
        return ResponseEntity.ok(ApiResponse.ok("Token renovado exitosamente", authService.refreshToken(refreshRequest)));
    }
}
