package com.sistemacafe.service;

import com.sistemacafe.dto.BaristaCreateRequestDto;
import com.sistemacafe.dto.StaffUserResponseDto;

import java.util.List;

/**
 * Contrato de servicios para la gestión administrativa de usuarios operativos (baristas).
 */
public interface UserManagementService {

    /**
     * Lista las cuentas registradas con rol operativo de barista.
     *
     * @return listado de usuarios barista
     */
    List<StaffUserResponseDto> listBaristas();

    /**
     * Crea una cuenta de usuario barista habilitada con su rol asignado.
     *
     * @param dto datos de registro del barista
     * @return usuario operativo creado sin exponer credenciales
     */
    StaffUserResponseDto createBarista(BaristaCreateRequestDto dto);

    /**
     * Habilita o deshabilita el acceso de una cuenta operativa, protegiendo las cuentas administrativas.
     *
     * @param id identificador del usuario
     * @param enabled nuevo estado de activación
     * @return usuario con el estado actualizado
     */
    StaffUserResponseDto updateUserStatus(Long id, boolean enabled);
}
