package com.sistemacafe.service;

import com.sistemacafe.dto.AuthResponseDto;
import com.sistemacafe.dto.LoginRequestDto;
import com.sistemacafe.dto.RefreshTokenRequestDto;
import com.sistemacafe.dto.RegisterRequestDto;

/**
 * Contrato de servicios de autenticación, registro público de clientes y renovación de tokens JWT.
 */
public interface AuthService {

    /**
     * Autentica a un usuario mediante nombre de usuario o correo y emite sus tokens JWT.
     *
     * @param loginRequest credenciales de acceso proporcionadas por el cliente
     * @return respuesta de autenticación con token de acceso, token de refresco y roles
     */
    AuthResponseDto login(LoginRequestDto loginRequest);

    /**
     * Registra un nuevo cliente en el sistema asignándole el rol predeterminado y emite sus tokens.
     *
     * @param registerRequest datos de registro del nuevo usuario
     * @return respuesta de autenticación para el usuario recién registrado
     */
    AuthResponseDto register(RegisterRequestDto registerRequest);

    /**
     * Valida un token de refresco vigente y genera un nuevo token de acceso JWT.
     *
     * @param refreshRequest solicitud con el token de refresco activo
     * @return respuesta de autenticación con el nuevo token de acceso
     */
    AuthResponseDto refreshToken(RefreshTokenRequestDto refreshRequest);
}
