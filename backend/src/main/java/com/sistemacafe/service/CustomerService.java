package com.sistemacafe.service;

import com.sistemacafe.dto.CustomerRequestDto;
import com.sistemacafe.dto.CustomerResponseDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Contrato de servicios para administración de clientes y programa de
 * fidelización.
 */
public interface CustomerService {

    /**
     * Registra un nuevo cliente verificando que su correo electrónico no esté
     * duplicado.
     *
     * @param requestDto datos de alta del cliente
     * @return cliente creado
     */
    CustomerResponseDto createCustomer(CustomerRequestDto requestDto);

    /**
     * Actualiza los datos de un cliente existente garantizando unicidad de correo.
     *
     * @param id         identificador del cliente
     * @param requestDto datos actualizados del cliente
     * @return cliente actualizado
     */
    CustomerResponseDto updateCustomer(Long id, CustomerRequestDto requestDto);

    /**
     * Obtiene o inicializa de forma segura la ficha del cliente autenticado actual (sin exponer PII en URL).
     *
     * @return perfil de cliente autenticado
     */
    CustomerResponseDto getCurrentCustomerProfile();

    /**
     * Consulta un cliente por su identificador único.
     *
     * @param id identificador del cliente
     * @return cliente encontrado
     */
    CustomerResponseDto getCustomerById(Long id);

    /**
     * Consulta un cliente por su dirección de correo electrónico normalizada.
     *
     * @param email correo electrónico del cliente
     * @return cliente encontrado
     */
    CustomerResponseDto getCustomerByEmail(String email);

    /**
     * Lista de forma paginada todos los clientes activos.
     *
     * @param pageable configuración de paginación
     * @return página de clientes activos
     */
    Page<CustomerResponseDto> getAllCustomers(Pageable pageable);

    /**
     * Busca clientes activos según un término coincidente en nombre, apellido o
     * correo.
     *
     * @param keyword  palabra clave de búsqueda
     * @param pageable configuración de paginación
     * @return página de clientes coincidentes
     */
    Page<CustomerResponseDto> searchCustomers(String keyword, Pageable pageable);

    /**
     * Realiza el borrado lógico desactivando la ficha del cliente.
     *
     * @param id identificador del cliente
     */
    void deactivateCustomer(Long id);

    /**
     * Suma puntos de fidelización al cliente indicado y recalcula su nivel.
     *
     * @param id     identificador del cliente
     * @param points cantidad de puntos a acreditar
     * @return cliente actualizado con sus puntos y nivel vigentes
     */
    CustomerResponseDto addLoyaltyPoints(Long id, int points);
}
