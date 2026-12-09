package com.sistemacafe.mapper;

import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.dto.CustomerRequestDto;
import com.sistemacafe.dto.CustomerResponseDto;
import org.springframework.stereotype.Component;

/**
 * Mapper encargado de convertir entre entidades {@link Customer} y DTOs de cliente.
 * Normaliza espacios, correos en minúsculas y campos opcionales antes de persistir o responder.
 */
@Component
public class CustomerMapper {

    /**
     * Convierte un DTO de creación/edición en una nueva entidad {@link Customer} activa.
     *
     * @param dto datos de entrada validados del cliente.
     * @return entidad lista para persistencia, o {@code null} si {@code dto} es nulo.
     */
    public Customer toEntity(CustomerRequestDto dto) {
        if (dto == null) return null;
        // Normalizar textos y correo electrónico a minúsculas para garantizar unicidad consistente
        return Customer.builder()
                .firstName(dto.getFirstName().trim())
                .lastName(dto.getLastName().trim())
                .email(dto.getEmail().toLowerCase().trim())
                .phone(dto.getPhone() != null ? dto.getPhone().trim() : null)
                .address(dto.getAddress() != null ? dto.getAddress().trim() : null)
                .active(true)
                .build();
    }

    /**
     * Proyecta una entidad {@link Customer} hacia su DTO de salida pública sin exponer datos internos.
     *
     * @param entity entidad de cliente recuperada de base de datos.
     * @return representación de respuesta del cliente, o {@code null} si {@code entity} es nulo.
     */
    public CustomerResponseDto toResponseDto(Customer entity) {
        if (entity == null) return null;
        return CustomerResponseDto.builder()
                .id(entity.getId())
                .firstName(entity.getFirstName())
                .lastName(entity.getLastName())
                .fullName(entity.getFullName())
                .email(entity.getEmail())
                .phone(entity.getPhone())
                .address(entity.getAddress())
                .loyaltyPoints(entity.getLoyaltyPoints())
                .tier(entity.getTier())
                .active(entity.isActive())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    /**
     * Actualiza los campos mutables de una entidad {@link Customer} existente a partir del DTO recibido.
     *
     * @param entity entidad persistida a modificar.
     * @param dto    nuevos valores validados del cliente.
     */
    public void updateEntityFromDto(Customer entity, CustomerRequestDto dto) {
        if (entity == null || dto == null) return;
        entity.setFirstName(dto.getFirstName().trim());
        entity.setLastName(dto.getLastName().trim());
        entity.setEmail(dto.getEmail().toLowerCase().trim());
        entity.setPhone(dto.getPhone() != null ? dto.getPhone().trim() : null);
        entity.setAddress(dto.getAddress() != null ? dto.getAddress().trim() : null);
    }
}
