// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para el agregado {@link Order},
// habilitando consultas transaccionales por número, cliente y estado junto con
// cálculos agregados de ingresos y volumen operativo para el dashboard.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.domain.model.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistencia y consulta operativa/analítica para órdenes ({@link Order}).
 */
@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    /**
     * Localiza una orden por su código de negocio único (ej. {@code ORD-A1B2C3D4}).
     *
     * @param orderNumber código público de la orden
     * @return {@link Optional} con la orden encontrada o vacío si no existe
     */
    Optional<Order> findByOrderNumber(String orderNumber);

    /**
     * Comprueba si ya existe una orden registrada con el número de negocio indicado.
     *
     * @param orderNumber código único de la orden
     * @return {@code true} si el número de orden ya está en uso
     */
    boolean existsByOrderNumber(String orderNumber);

    /**
     * Lista de manera paginada el historial de órdenes pertenecientes a un cliente específico.
     *
     * @param customerId identificador del cliente propietario
     * @param pageable   parámetros de paginación y ordenamiento
     * @return página de órdenes del cliente
     */
    Page<Order> findByCustomerId(Long customerId, Pageable pageable);

    /**
     * Filtra órdenes de manera paginada por un estado específico del ciclo de vida.
     *
     * @param status   estado operativo a consultar
     * @param pageable parámetros de paginación y ordenamiento
     * @return página de órdenes en el estado solicitado
     */
    Page<Order> findByStatus(OrderStatus status, Pageable pageable);

    /**
     * Recupera todas las órdenes creadas dentro de una ventana temporal inclusiva.
     *
     * @param startDate fecha/hora inicial (inclusive)
     * @param endDate   fecha/hora final (inclusive)
     * @return lista de órdenes creadas en el intervalo
     */
    @Query("SELECT o FROM Order o WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate")
    List<Order> findOrdersBetween(@Param("startDate") LocalDateTime startDate,
                                  @Param("endDate") LocalDateTime endDate);

    /**
     * Calcula los ingresos totales en un intervalo temporal excluyendo órdenes canceladas.
     * <p>
     * Puede devolver {@code null} cuando no existen registros válidos en el periodo;
     * la capa de servicio normaliza dicho valor a {@link BigDecimal#ZERO}.
     *
     * @param cancelledStatus estado cancelado a excluir del cálculo
     * @param startDate       fecha/hora inicial del periodo
     * @param endDate         fecha/hora final del periodo
     * @return suma de {@code totalAmount} o {@code null} si no hay coincidencias
     */
    @Query("SELECT SUM(o.totalAmount) FROM Order o WHERE o.status != :cancelledStatus " +
           "AND o.createdAt >= :startDate AND o.createdAt <= :endDate")
    BigDecimal calculateTotalRevenueBetween(@Param("cancelledStatus") OrderStatus cancelledStatus,
                                            @Param("startDate") LocalDateTime startDate,
                                            @Param("endDate") LocalDateTime endDate);

    /**
     * Calcula los ingresos históricos acumulados excluyendo órdenes canceladas.
     *
     * @param cancelledStatus estado cancelado a excluir del cálculo
     * @return suma histórica de {@code totalAmount} o {@code null} si no existen órdenes válidas
     */
    @Query("SELECT SUM(o.totalAmount) FROM Order o WHERE o.status != :cancelledStatus")
    BigDecimal calculateTotalRevenue(@Param("cancelledStatus") OrderStatus cancelledStatus);

    /**
     * Cuenta cuántas órdenes se encuentran actualmente en un estado determinado.
     *
     * @param status estado operativo a contabilizar
     * @return número de órdenes en dicho estado
     */
    long countByStatus(OrderStatus status);

    /**
     * Contabiliza las órdenes creadas dentro de un rango temporal inclusivo.
     *
     * @param startDate fecha/hora de inicio (inclusive)
     * @param endDate   fecha/hora de fin (inclusive)
     * @return total de órdenes generadas en la ventana de tiempo
     */
    @Query("SELECT COUNT(o) FROM Order o WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate")
    long countOrdersCreatedBetween(@Param("startDate") LocalDateTime startDate,
                                   @Param("endDate") LocalDateTime endDate);
}
