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

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Tag(name = "Personal y Baristas", description = "Gestión de cuentas operativas de barista controlada por permisos granulares")
public class UserController {

    private final UserManagementService userManagementService;

    @GetMapping("/baristas")
    @PreAuthorize("hasAnyAuthority('STAFF_BARISTA_MANAGE', 'USER_MANAGE')")
    @Operation(summary = "Listar baristas registrados", description = "Retorna todas las cuentas operativas con rol de barista")
    public ResponseEntity<ApiResponse<List<StaffUserResponseDto>>> listBaristas() {
        List<StaffUserResponseDto> baristas = userManagementService.listBaristas();
        return ResponseEntity.ok(ApiResponse.ok(
                "Listado de baristas obtenido",
                baristas,
                Map.of("count", baristas.size())
        ));
    }

    @PostMapping("/baristas")
    @PreAuthorize("hasAuthority('STAFF_BARISTA_MANAGE')")
    @Operation(summary = "Registrar nuevo barista", description = "Crea una cuenta operativa con rol barista (requiere permiso STAFF_BARISTA_MANAGE)")
    public ResponseEntity<ApiResponse<StaffUserResponseDto>> createBarista(@Valid @RequestBody BaristaCreateRequestDto request) {
        return new ResponseEntity<>(
                ApiResponse.created("Barista registrado exitosamente", userManagementService.createBarista(request)),
                HttpStatus.CREATED
        );
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('USER_MANAGE')")
    @Operation(summary = "Activar o desactivar cuenta operativa", description = "Habilita o suspende el acceso de una cuenta operativa (requiere permiso USER_MANAGE)")
    public ResponseEntity<ApiResponse<StaffUserResponseDto>> updateBaristaStatus(
            @PathVariable Long id,
            @RequestParam boolean enabled) {
        return ResponseEntity.ok(ApiResponse.ok(
                "Estado de cuenta actualizado exitosamente",
                userManagementService.updateUserStatus(id, enabled)
        ));
    }
}
