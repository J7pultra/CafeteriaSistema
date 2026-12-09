package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * DTO de trazabilidad de comandas devuelto por la herramienta {@code rastrear_orden}.
 *
 * <p>Traduce el estado operativo devuelto por el backend REST en métricas comprensibles para el
 * cliente y la interfaz gráfica: porcentaje de avance, tiempo estimado de entrega y {@code targetId}
 * para resaltar dinámicamente la tarjeta de la orden en el frontend React.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderTrackDto {
    /** Código legible de seguimiento de la orden (ejemplo: {@code ORD-2026-0001}). */
    private String orderNumber;
    /** Nombre del cliente titular de la comanda. */
    private String customerName;
    /** Correo electrónico del cliente asociado a la orden. */
    private String customerEmail;
    /** Estado actual normalizado de la orden (ej. {@code PENDING}, {@code PREPARING}, {@code READY}, {@code DELIVERED}, {@code CANCELLED} o {@code NO_ENCONTRADA}). */
    private String status;
    /** Monto total facturado de la orden en USD. */
    private BigDecimal totalAmount;
    /** Cantidad total de ítems incluidos en el pedido. */
    private Integer itemCount;
    /** Porcentaje numérico de avance calculado según el estado (0, 15, 35, 65, 90 o 100). */
    private Integer progressPercentage;
    /** Estimación textual del tiempo restante o estado de entrega en barra. */
    private String estimatedTime;
    /** Lista resumida de ítems incluidos en la comanda. */
    private List<String> itemsSummary;
    /** Mensaje resumen legible para respuesta directa del agente conversacional. */
    private String message;
    /** Identificador DOM determinístico ({@code order-card-<id>}) usado por el frontend para enfocar la tarjeta del pedido. */
    private String targetId;
}
