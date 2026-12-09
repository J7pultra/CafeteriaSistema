// ============================================================================
// Rol arquitectónico: Entidad de detalle JPA (`order_items`) perteneciente al
// agregado {@link Order}, responsable de congelar el precio unitario histórico
// del {@link Product} vendido y calcular su subtotal de línea.
// ============================================================================
package com.sistemacafe.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Línea individual de producto dentro de una {@link Order}, persistida en {@code order_items}.
 * <p>
 * Mantiene relaciones {@code @ManyToOne(fetch = LAZY, optional = false)} hacia {@link Order}
 * y {@link Product}, indexadas por {@code order_id} y {@code product_id} para acelerar
 * agregaciones analíticas de ventas por categoría y productos más vendidos.
 * Almacena {@code unitPrice} en el momento de la compra para aislar órdenes pasadas de
 * futuros cambios de precio en el catálogo.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = {"order", "product"})
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@Entity
@Table(
    name = "order_items",
    indexes = {
        @Index(name = "idx_order_items_order", columnList = "order_id"),
        @Index(name = "idx_order_items_product", columnList = "product_id")
    }
)
public class OrderItem implements Serializable {

    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    /** Precio unitario capturado al confirmar la compra para preservar integridad contable histórica. */
    @Column(name = "unit_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "subtotal_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal subtotalAmount;

    /**
     * Retorna el subtotal de la línea, calculándolo bajo demanda si aún no ha sido inicializado.
     *
     * @return subtotal de la línea ({@code unitPrice * quantity}) o {@link BigDecimal#ZERO} si faltan datos
     */
    public BigDecimal getSubtotalAmount() {
        if (this.subtotalAmount == null) {
            calculateSubtotal();
        }
        return this.subtotalAmount != null ? this.subtotalAmount : BigDecimal.ZERO;
    }

    /**
     * Calcula y almacena en {@code subtotalAmount} el producto de {@code unitPrice} por {@code quantity}.
     * <p>
     * Si alguno de los dos operandos es nulo, asigna {@link BigDecimal#ZERO} para evitar {@code NullPointerException}.
     */
    public void calculateSubtotal() {
        if (this.unitPrice != null && this.quantity != null) {
            this.subtotalAmount = this.unitPrice.multiply(BigDecimal.valueOf(this.quantity));
        } else {
            this.subtotalAmount = BigDecimal.ZERO;
        }
    }
}
