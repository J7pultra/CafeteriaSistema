// ============================================================================
// Rol arquitectónico: Enumeración canónica de los roles base del modelo de
// seguridad híbrido RBAC/PBAC, usada como clave nominal en `roles.name` y
// compatibilidad directa con el prefijo `ROLE_` de Spring Security.
// ============================================================================
package com.sistemacafe.domain.enums;

/**
 * Roles base del sistema de autenticación y autorización de Sistema Café.
 * <p>
 * Aunque la tabla {@code roles} almacena el nombre como cadena extensible para permitir
 * futuros roles dinámicos, {@code DataInitializer}, {@code RoleRepository} y los servicios
 * de identidad emplean estas constantes como catálogo maestro de roles iniciales:
 * <ul>
 *   <li>{@link #ROLE_ADMIN}: control total de catálogo, personal, auditoría y métricas.</li>
 *   <li>{@link #ROLE_BARISTA}: operación diaria de pedidos, clientes y ajustes de stock.</li>
 *   <li>{@link #ROLE_CUSTOMER}: acceso de autoservicio para compras e historial propio.</li>
 * </ul>
 */
public enum RoleType {
    ROLE_ADMIN,
    ROLE_BARISTA,
    ROLE_CUSTOMER
}
