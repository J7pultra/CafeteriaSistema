package com.sistemacafe.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * DTO de salida estructurada para perfil de cliente y beneficios de fidelización.
 *
 * <p>Es generado por {@code CustomerLoyaltyTools.consultarClienteEmail} a partir de los datos
 * recuperados desde {@code GET /api/v1/customers/email/{email}} y reutilizado internamente para
 * calcular progresión de puntos y descuentos automáticos según el nivel de membresía.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerLoyaltyDto {
    /** Correo electrónico identificador del cliente consultado. */
    private String email;
    /** Nombre completo ensamblado ({@code firstName + lastName}) o respaldo cuando no está registrado. */
    private String fullName;
    /** Teléfono de contacto registrado en el backend o {@code "No registrado"} por defecto. */
    private String phone;
    /** Nivel actual en el programa de lealtad ({@code BRONCE}, {@code PLATA}, {@code ORO}, {@code PLATINO}). */
    private String tier;
    /** Saldo acumulado de puntos de fidelidad del cliente. */
    private Integer loyaltyPoints;
    /** Porcentaje de descuento vigente asociado al {@code tier} (0, 5, 10 o 15). */
    private BigDecimal discountPercentage;
    /** Indica si la cuenta de cliente figura activa en el sistema. */
    private Boolean active;
    /** Resumen legible de estado de membresía o notificación de cliente no encontrado. */
    private String message;
}
