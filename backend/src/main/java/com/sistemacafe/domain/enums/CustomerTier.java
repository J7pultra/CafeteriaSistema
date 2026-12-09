// ============================================================================
// Rol arquitectónico: Enumeración de dominio que representa los niveles del
// programa de fidelización de clientes, persistidos como texto en `customers`
// y recalculados dinámicamente según los puntos acumulados.
// ============================================================================
package com.sistemacafe.domain.enums;

/**
 * Niveles de lealtad del cliente dentro del programa de recompensas de Sistema Café.
 * <p>
 * La promoción entre niveles se evalúa automáticamente en {@code Customer.recalculateTier()}
 * a partir del saldo en {@code loyaltyPoints}:
 * <ul>
 *   <li>{@link #BRONZE}: nivel inicial ({@code < 200} puntos).</li>
 *   <li>{@link #SILVER}: nivel intermedio ({@code >= 200} puntos).</li>
 *   <li>{@link #GOLD}: nivel preferente ({@code >= 500} puntos).</li>
 *   <li>{@link #PLATINUM}: nivel máximo ({@code >= 1000} puntos).</li>
 * </ul>
 */
public enum CustomerTier {
    BRONZE,
    SILVER,
    GOLD,
    PLATINUM
}
