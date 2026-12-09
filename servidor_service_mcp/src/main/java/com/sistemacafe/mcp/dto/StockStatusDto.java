package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * DTO de diagnóstico de existencias de inventario devuelto por {@code InventoryTools.consultarStock}.
 *
 * <p>Evalúa la disponibilidad física de un producto por SKU frente al umbral mínimo operativo
 * (10 unidades), clasificándolo en {@code OPTIMO}, {@code STOCK_CRITICO} o {@code NO_REGISTRADO}.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StockStatusDto {
    /** Código SKU del producto consultado. */
    private String sku;
    /** Nombre del producto o {@code "No encontrado"} si no existe en backend ni respaldo. */
    private String name;
    /** Cantidad de unidades disponibles actualmente en inventario. */
    private Integer currentStock;
    /** Umbral mínimo de seguridad configurado para disparar alertas de reposición (10 unidades). */
    private Integer minThreshold;
    /** Estado calculado del inventario ({@code OPTIMO}, {@code STOCK_CRITICO} o {@code NO_REGISTRADO}). */
    private String status;
    /** Precio unitario vigente del producto en USD (nulo si no fue encontrado). */
    private BigDecimal price;
    /** Bandera booleana que indica si {@code currentStock <= minThreshold}. */
    private Boolean isLowStock;
    /** Mensaje descriptivo con el resultado de la verificación de stock. */
    private String message;
}
