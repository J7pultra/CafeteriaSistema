// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para líneas de detalle
// {@link OrderItem}, orientado tanto a consultas por orden/producto como a
// agregaciones analíticas JPQL de ventas por categoría y ranking de productos.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.domain.model.OrderItem;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Contrato de persistencia y agregación analítica sobre {@link OrderItem}.
 */
@Repository
public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

    /**
     * Obtiene todas las líneas de detalle asociadas a una orden específica.
     *
     * @param orderId identificador de la orden padre
     * @return lista de ítems pertenecientes a la orden
     */
    List<OrderItem> findByOrderId(Long orderId);

    /**
     * Obtiene todas las líneas de venta históricas en las que intervino un producto dado.
     *
     * @param productId identificador del producto
     * @return lista de líneas asociadas al producto
     */
    List<OrderItem> findByProductId(Long productId);

    /**
     * Agrega los ingresos brutos por categoría de producto excluyendo órdenes canceladas.
     * <p>
     * Cada fila del resultado contiene {@code [ProductCategory, BigDecimal]}.
     *
     * @param cancelledStatus estado cancelado a excluir de la agregación contable
     * @return lista de tuplas con categoría y monto acumulado de subtotales
     */
    @Query("SELECT oi.product.category, SUM(oi.subtotalAmount) " +
           "FROM OrderItem oi WHERE oi.order.status != :cancelledStatus " +
           "GROUP BY oi.product.category")
    List<Object[]> sumSalesByCategory(@Param("cancelledStatus") OrderStatus cancelledStatus);

    /**
     * Obtiene el ranking de productos más vendidos por unidades acumuladas, excluyendo
     * órdenes canceladas y acotando el tamaño del top mediante {@link Pageable}.
     * <p>
     * Cada fila retorna {@code [productId, productName, totalUnitsSold, totalRevenue]}.
     *
     * @param cancelledStatus estado cancelado a excluir de la métrica
     * @param pageable        paginación usada para limitar el número máximo de resultados (ej. Top 5)
     * @return lista ordenada descendentemente por unidades vendidas
     */
    @Query("SELECT oi.product.id, oi.product.name, SUM(oi.quantity), SUM(oi.subtotalAmount) " +
           "FROM OrderItem oi WHERE oi.order.status != :cancelledStatus " +
           "GROUP BY oi.product.id, oi.product.name ORDER BY SUM(oi.quantity) DESC")
    List<Object[]> findTopSellingProducts(@Param("cancelledStatus") OrderStatus cancelledStatus, Pageable pageable);
}
