package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * DTO de representación del producto de cafetería intercambiado con el Backend REST.
 *
 * <p>Actúa como modelo común entre {@code BackendApiClient} (deserialización desde
 * {@code /api/v1/products}), {@code CatalogTools} e {@code InventoryTools}. Mantiene compatibilidad
 * dual entre {@code price} y {@code unitPrice} según la versión de payload devuelta por el backend.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CoffeeProductDto {
    /** Identificador primario del producto en base de datos (requerido para rutas {@code PATCH /products/{id}/stock}). */
    private Long id;
    /** Código SKU único del artículo (normalizado en mayúsculas, ej. {@code CAF-HOT-001}). */
    private String sku;
    /** Nombre comercial visible en menú y respuestas del asistente. */
    private String name;
    /** Categoría operativa del catálogo ({@code BEBIDAS_CALIENTES}, {@code BEBIDAS_FRIAS}, {@code REPOSTERIA}, etc.). */
    private String category;
    /** Precio de venta vigente en USD; si viene nulo desde el backend, {@code normalizePrice} lo sincroniza con {@code unitPrice}. */
    private BigDecimal price;
    /** Campo espejo de precio unitario mantenido por compatibilidad de contrato con el backend REST. */
    private BigDecimal unitPrice;
    /** Existencia física disponible en inventario expresada en unidades. */
    private Integer stockQuantity;
    /** Descripción comercial y notas sensoriales o de preparación del producto. */
    private String description;
    /** URL opcional de imagen asociada al producto para tarjetas visuales del frontend. */
    private String imageUrl;
    /** Indica si el producto se encuentra habilitado para venta al público en catálogo. */
    private Boolean active;
}
