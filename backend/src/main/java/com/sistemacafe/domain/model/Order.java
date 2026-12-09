// ============================================================================
// Rol arquitectónico: Agregado raíz JPA de pedidos (`orders`), que encapsula
// la relación con `Customer` y sus líneas `OrderItem`, garantizando consistencia
// financiera (subtotal, descuento, IVA 12% y total) mediante invariantes de dominio.
// ============================================================================
package com.sistemacafe.domain.model;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.domain.enums.PaymentMethod;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Entidad raíz de una orden de compra en cafetería persistida en la tabla {@code orders}.
 * <p>
 * Relaciones y reglas estructurales:
 * <ul>
 *   <li>{@code @ManyToOne(fetch = LAZY, optional = false)} hacia {@link Customer} ({@code customer_id}),
 *       evitando cargas innecesarias del grafo de clientes en listados masivos.</li>
 *   <li>{@code @OneToMany(mappedBy = "order", cascade = ALL, orphanRemoval = true)} hacia {@link OrderItem},
 *       gestionando el ciclo de vida completo de las líneas desde el agregado padre.</li>
 *   <li>Restricción única {@code uk_orders_number} e índices sobre {@code order_number},
 *       {@code customer_id}, {@code status} y {@code created_at} para consultas operativas y métricas.</li>
 *   <li>Excluye {@code customer} e {@code items} de {@code toString()} para prevenir recursión infinita
 *       y excepciones de carga perezosa fuera de sesión.</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = {"customer", "items"})
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@Entity
@Table(
    name = "orders",
    indexes = {
        @Index(name = "idx_orders_number", columnList = "order_number"),
        @Index(name = "idx_orders_customer", columnList = "customer_id"),
        @Index(name = "idx_orders_status", columnList = "status"),
        @Index(name = "idx_orders_created_at", columnList = "created_at")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_orders_number", columnNames = "order_number")
    }
)
public class Order extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Código único de negocio (ej. {@code ORD-XXXXXXXX}) usado como clave natural en {@code equals/hashCode}. */
    @EqualsAndHashCode.Include
    @Column(name = "order_number", nullable = false, length = 36)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private OrderStatus status = OrderStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 30)
    private PaymentMethod paymentMethod;

    @Builder.Default
    @Column(name = "subtotal", nullable = false, precision = 12, scale = 2)
    private BigDecimal subtotal = BigDecimal.ZERO;

    @Builder.Default
    @Column(name = "tax", nullable = false, precision = 12, scale = 2)
    private BigDecimal tax = BigDecimal.ZERO;

    @Builder.Default
    @Column(name = "discount", nullable = false, precision = 12, scale = 2)
    private BigDecimal discount = BigDecimal.ZERO;

    @Builder.Default
    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount = BigDecimal.ZERO;

    @Column(name = "notes", length = 300)
    private String notes;

    @Builder.Default
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<OrderItem> items = new ArrayList<>();

    /**
     * Agrega una línea de detalle manteniendo la sincronización bidireccional {@code item.order = this}
     * y recalculando los totales de la orden con la tasa impositiva por defecto del 12%.
     *
     * @param item línea de producto a incorporar; si es {@code null} no produce cambios
     */
    public void addItem(OrderItem item) {
        if (item != null) {
            items.add(item);
            item.setOrder(this);
            recalculateTotals(BigDecimal.valueOf(0.12)); // default 12% IVA
        }
    }

    /**
     * Retira una línea de detalle desvinculando la referencia padre (disparando {@code orphanRemoval})
     * y recalcula los importes de la orden con el IVA estándar del 12%.
     *
     * @param item línea de producto a remover; si es {@code null} no produce cambios
     */
    public void removeItem(OrderItem item) {
        if (item != null) {
            items.remove(item);
            item.setOrder(null);
            recalculateTotals(BigDecimal.valueOf(0.12));
        }
    }

    /**
     * Recalcula de forma determinista {@code subtotal}, {@code tax} y {@code totalAmount}
     * con precisión financiera de dos decimales ({@link RoundingMode#HALF_UP}).
     * <p>
     * Suma los subtotales de las líneas, resta el descuento evitando bases negativas
     * ({@code max(0)}) y aplica la tasa {@code taxRate} indicada sobre la base imponible.
     *
     * @param taxRate alícuota fiscal decimal (por ejemplo {@code 0.12} para 12%); si es {@code null} asume {@code 0}
     */
    public void recalculateTotals(BigDecimal taxRate) {
        BigDecimal sumSubtotal = items.stream()
                .map(item -> item != null && item.getSubtotalAmount() != null ? item.getSubtotalAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        this.subtotal = sumSubtotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal discountApplied = this.discount != null ? this.discount : BigDecimal.ZERO;
        BigDecimal taxableAmount = this.subtotal.subtract(discountApplied).max(BigDecimal.ZERO);

        BigDecimal effectiveTaxRate = taxRate != null ? taxRate : BigDecimal.ZERO;
        this.tax = taxableAmount.multiply(effectiveTaxRate).setScale(2, RoundingMode.HALF_UP);
        this.totalAmount = taxableAmount.add(this.tax).setScale(2, RoundingMode.HALF_UP);
    }
}
