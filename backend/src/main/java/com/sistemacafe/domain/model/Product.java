// ============================================================================
// Rol arquitectónico: Entidad JPA de catálogo e inventario (`products`),
// protegida por bloqueo optimista heredado de {@link AuditableEntity} para
// evitar condiciones de carrera sobre el stock al procesar órdenes concurrentes.
// ============================================================================
package com.sistemacafe.domain.model;

import com.sistemacafe.domain.enums.ProductCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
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

/**
 * Entidad persistente que representa un producto comercializable del catálogo de cafetería.
 * <p>
 * Mapeada a la tabla {@code products} con restricción de unicidad {@code uk_products_sku} e
 * índices en {@code sku}, {@code category} y {@code active}. Encapsula invariantes de control
 * de inventario ({@link #reduceStock(int)}, {@link #addStock(int)}, {@link #isLowStock(int)})
 * y emplea desactivación lógica ({@code active = false}) para preservar integridad referencial
 * con históricos en {@code order_items}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@Entity
@Table(
    name = "products",
    indexes = {
        @Index(name = "idx_products_sku", columnList = "sku"),
        @Index(name = "idx_products_category", columnList = "category"),
        @Index(name = "idx_products_active", columnList = "active")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_products_sku", columnNames = "sku")
    }
)
public class Product extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Código único de inventario (Stock Keeping Unit); define igualdad lógica entre entidades. */
    @EqualsAndHashCode.Include
    @Column(name = "sku", nullable = false, length = 50)
    private String sku;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 40)
    private ProductCategory category;

    @Column(name = "unit_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "stock_quantity", nullable = false)
    private Integer stockQuantity;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "image_url", columnDefinition = "TEXT")
    private String imageUrl;

    @Builder.Default
    @Column(name = "active", nullable = false)
    private boolean active = true;

    /**
     * Alias de lectura sobre {@code unitPrice} mantenido por compatibilidad con contratos previos.
     *
     * @return precio unitario actual del producto
     */
    public BigDecimal getPrice() {
        return this.unitPrice;
    }

    /**
     * Alias de escritura sobre {@code unitPrice} mantenido por compatibilidad con contratos previos.
     *
     * @param price nuevo precio unitario a asignar
     */
    public void setPrice(BigDecimal price) {
        this.unitPrice = price;
    }

    /**
     * Descuenta unidades del inventario disponible validando cantidad positiva y suficiencia de stock.
     * <p>
     * Resguarda la invariante de dominio impidiendo inventarios negativos incluso ante llamadas directas.
     *
     * @param quantity cantidad de unidades a descontar (debe ser mayor a cero)
     * @throws IllegalArgumentException si {@code quantity <= 0}
     * @throws IllegalStateException    si {@code stockQuantity < quantity}
     */
    public void reduceStock(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("La cantidad a descontar debe ser mayor a cero.");
        }
        if (this.stockQuantity < quantity) {
            throw new IllegalStateException("Stock insuficiente para el producto: " + this.name + " (SKU: " + this.sku + ")");
        }
        this.stockQuantity -= quantity;
    }

    /**
     * Incrementa el inventario disponible del producto tras reabastecimiento o cancelación de orden.
     *
     * @param quantity cantidad de unidades a sumar (debe ser mayor a cero)
     * @throws IllegalArgumentException si {@code quantity <= 0}
     */
    public void addStock(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("La cantidad a añadir debe ser mayor a cero.");
        }
        this.stockQuantity += quantity;
    }

    /**
     * Evalúa si el inventario actual se encuentra en nivel crítico igual o inferior al umbral dado.
     *
     * @param threshold umbral máximo de unidades considerado como stock bajo (por defecto 10 en mappers/servicios)
     * @return {@code true} si {@code stockQuantity <= threshold}
     */
    public boolean isLowStock(int threshold) {
        return this.stockQuantity <= threshold;
    }
}
