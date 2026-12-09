// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para {@link Customer},
// responsable de búsquedas por correo único, listados activos paginados,
// segmentación por nivel de lealtad y conteo analítico para el dashboard.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.CustomerTier;
import com.sistemacafe.domain.model.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistencia y consulta para la entidad {@link Customer}.
 */
@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {

    /**
     * Busca un cliente por su dirección de correo electrónico única (normalizada en minúsculas).
     *
     * @param email correo electrónico del cliente
     * @return {@link Optional} con el cliente encontrado o vacío si no existe
     */
    Optional<Customer> findByEmail(String email);

    /**
     * Verifica si ya existe un cliente registrado con el correo electrónico indicado.
     *
     * @param email correo electrónico a validar antes de crear o actualizar
     * @return {@code true} si el correo ya está asignado a un registro en {@code customers}
     */
    boolean existsByEmail(String email);

    /**
     * Recupera de forma paginada únicamente los clientes vigentes ({@code active = true}).
     *
     * @param pageable configuración de página, tamaño y ordenamiento
     * @return página de clientes activos
     */
    Page<Customer> findByActiveTrue(Pageable pageable);

    /**
     * Obtiene todos los clientes pertenecientes a un nivel específico del programa de lealtad.
     *
     * @param tier nivel de fidelización ({@link CustomerTier}) a filtrar
     * @return lista de clientes clasificados en dicho nivel
     */
    List<Customer> findByTier(CustomerTier tier);

    /**
     * Ejecuta una búsqueda textual insensible a mayúsculas sobre clientes activos,
     * coincidiendo parcialmente por nombre, apellido o correo electrónico.
     *
     * @param keyword  término de búsqueda libre ingresado por el operador
     * @param pageable parámetros de paginación y ordenamiento
     * @return página de clientes activos que coinciden con el criterio
     */
    @Query("SELECT c FROM Customer c WHERE c.active = true AND " +
           "(LOWER(c.firstName) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           " LOWER(c.lastName) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           " LOWER(c.email) LIKE LOWER(CONCAT('%', :keyword, '%')))")
    Page<Customer> searchCustomers(@Param("keyword") String keyword, Pageable pageable);

    /**
     * Contabiliza los clientes registrados dentro de una ventana temporal inclusiva
     * para métricas de crecimiento semanal en el panel ejecutivo.
     *
     * @param startDate fecha/hora de inicio del intervalo (inclusive)
     * @param endDate   fecha/hora de fin del intervalo (inclusive)
     * @return total de clientes creados en el rango especificado
     */
    @Query("SELECT COUNT(c) FROM Customer c WHERE c.createdAt >= :startDate AND c.createdAt <= :endDate")
    long countCustomersCreatedBetween(@Param("startDate") LocalDateTime startDate,
                                      @Param("endDate") LocalDateTime endDate);
}
