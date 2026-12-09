/**
 * Utilidades centralizadas de enrutamiento por rol para evitar redirecciones
 * erróneas hacia `/store` cuando personal operativo (`ROLE_ADMIN` / `ROLE_BARISTA`)
 * intenta acceder a rutas no autorizadas.
 */

/** Indica si el usuario pertenece al personal operativo (Administrador o Barista). */
export function isOperationalStaff(roles?: string[] | null): boolean {
  if (!Array.isArray(roles)) return false
  return roles.includes('ROLE_ADMIN') || roles.includes('ROLE_BARISTA')
}

/**
 * Devuelve la ruta principal correspondiente al rol de mayor jerarquía del usuario:
 * - `ROLE_ADMIN` -> `/dashboard`
 * - `ROLE_BARISTA` -> `/orders`
 * - `ROLE_CUSTOMER` / visitante -> `/store`
 */
export function getDefaultRouteForRoles(roles?: string[] | null): string {
  if (!Array.isArray(roles)) return '/store'
  if (roles.includes('ROLE_ADMIN')) return '/dashboard'
  if (roles.includes('ROLE_BARISTA')) return '/orders'
  return '/store'
}
