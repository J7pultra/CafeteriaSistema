package com.sistemacafe.controller;

import com.sistemacafe.dto.BaristaCreateRequestDto;
import com.sistemacafe.dto.StaffUserResponseDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.service.UserManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Controlador REST administrativo para gestionar cuentas operativas de personal (baristas)
 * bajo control estricto de permisos PBAC en {@code /api/v1/users}.
 *
 * <p>Separa el aprovisionamiento de baristas ({@code STAFF_BARISTA_MANAGE}) del flujo público de
 * autoregistro de clientes, e impide mediante validaciones de negocio la suspensión de cuentas
 * administradoras desde este endpoint operativo.
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Tag(name = "Personal y Baristas", description = "Gestión de cuentas operativas de barista controlada por permisos granulares")
public class UserController {

    private final UserManagementService userManagementService;

    /**
     * Lista todas las cuentas registradas con rol {@code ROLE_BARISTA}.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAnyAuthority('STAFF_BARISTA_MANAGE', 'USER_MANAGE')")}:
     * permite consulta a supervisores y administradores con cualquiera de los dos permisos de gestión.
     *
     * @return lista de baristas con metadato {@code count}
     */
    @GetMapping("/baristas")
    @PreAuthorize("hasAnyAuthority('STAFF_BARISTA_MANAGE', 'USER_MANAGE')")
    @Operation(summary = "Listar baristas registrados", description = "Retorna todas las cuentas operativas con rol de barista")
    public ResponseEntity<ApiResponse<List<StaffUserResponseDto>>> listBaristas() {
        // Paso 1: Recuperar la lista de cuentas con rol ROLE_BARISTA desde el servicio.
        List<StaffUserResponseDto> baristas = userManagementService.listBaristas();
        // Paso 2: Retornar respuesta uniforme incluyendo el conteo total en metadata.
        return ResponseEntity.ok(ApiResponse.ok(
                "Listado de baristas obtenido",
                baristas,
                Map.of("count", baristas.size())
        ));
    }

    /**
     * Crea una nueva cuenta operativa con rol exclusivo {@code ROLE_BARISTA} y contraseña cifrada.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('STAFF_BARISTA_MANAGE')")}: restringido a personal
     * autorizado para dar de alta staff operativo.
     *
     * @param request DTO validado con username, correo y contraseña inicial del barista
     * @return respuesta HTTP 201 Created con la ficha sin credenciales del nuevo barista
     */
    @PostMapping("/baristas")
    @PreAuthorize("hasAuthority('STAFF_BARISTA_MANAGE')")
    @Operation(summary = "Registrar nuevo barista", description = "Crea una cuenta operativa con rol barista (requiere permiso STAFF_BARISTA_MANAGE)")
    public ResponseEntity<ApiResponse<StaffUserResponseDto>> createBarista(@Valid @RequestBody BaristaCreateRequestDto request) {
        // Delegar creación auditada de cuenta barista y retornar HTTP 201 Created.
        return new ResponseEntity<>(
                ApiResponse.created("Barista registrado exitosamente", userManagementService.createBarista(request)),
                HttpStatus.CREATED
        );
    }

    /**
     * Habilita o suspende el acceso de una cuenta operativa existente.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('USER_MANAGE')")}: reservado a administradores
     * responsables del control de acceso de cuentas de staff.
     *
     * @param id identificador del usuario objetivo
     * @param enabled {@code true} para activar la cuenta, {@code false} para suspenderla
     * @return ficha actualizada del usuario operativo
     */
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('USER_MANAGE')")
    @Operation(summary = "Activar o desactivar cuenta operativa", description = "Habilita o suspende el acceso de una cuenta operativa (requiere permiso USER_MANAGE)")
    public ResponseEntity<ApiResponse<StaffUserResponseDto>> updateBaristaStatus(
            @PathVariable Long id,
            @RequestParam boolean enabled) {
        // Actualizar estado enabled verificando en servicio que no se desactive un administrador.
        return ResponseEntity.ok(ApiResponse.ok(
                "Estado de cuenta actualizado exitosamente",
                userManagementService.updateUserStatus(id, enabled)
        ));
    }
}
