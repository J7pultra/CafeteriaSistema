import React from 'react'
import { Navigate, Outlet } from 'react-router-dom'
import { useAuth } from '../../context/AuthContext'
import LoadingSpinner from '../common/LoadingSpinner'
import { getDefaultRouteForRoles, isOperationalStaff } from '../../utils/roleRouting'

/**
 * Propiedades del guardia de rutas {@link ProtectedRoute}.
 */
interface ProtectedRouteProps {
  requiredRole?: string
  requiredPermission?: string
  /** Exige sesión iniciada (por defecto `true`). */
  requireAuth?: boolean
  /** Bloquea al personal operativo (`ROLE_ADMIN` / `ROLE_BARISTA`) de rutas exclusivas de clientes. */
  customerOnly?: boolean
}

/**
 * Guardia declarativo de autorización basado en RBAC (`requiredRole`), PBAC
 * (`requiredPermission`) y aislamiento de rutas de cliente (`customerOnly`).
 */
export const ProtectedRoute: React.FC<ProtectedRouteProps> = ({
  requiredRole,
  requiredPermission,
  requireAuth = true,
  customerOnly = false,
}) => {
  const { user, isAuthenticated, isLoading, hasRole, hasPermission } = useAuth()

  // Espera a que AuthContext rehidrate token/usuario antes de redirigir
  if (isLoading) {
    return <LoadingSpinner label="Verificando sesión segura..." />
  }

  // Redirige a autenticación si la ruta exige sesión activa
  if (requireAuth && !isAuthenticated) {
    return <Navigate to="/login" replace />
  }

  // Impide que personal operativo (Barista/Admin) acceda a la tienda, carrito o pedidos de cliente
  if (customerOnly && isAuthenticated && isOperationalStaff(user?.roles)) {
    return <Navigate to={getDefaultRouteForRoles(user?.roles)} replace />
  }

  // Control de acceso basado en permisos granulares (PBAC, p. ej. AUDIT_READ)
  if (requiredPermission && !hasPermission(requiredPermission)) {
    return (
      <div style={{ padding: '40px', textAlign: 'center' }}>
        <h2 style={{ color: 'var(--accent-red)', marginBottom: '12px' }}>Acceso Restringido</h2>
        <p style={{ color: 'var(--text-muted)' }}>
          Tu cuenta no posee el permiso requerido ({requiredPermission}) para consultar este módulo.
        </p>
      </div>
    )
  }

  // Control de acceso basado en rol (RBAC): redirige siempre a la vista principal del rol real del usuario
  if (requiredRole && !hasRole(requiredRole)) {
    const fallbackRoute = getDefaultRouteForRoles(user?.roles)
    return <Navigate to={fallbackRoute} replace />
  }

  // Autorización concedida: renderiza la ruta hija correspondiente
  return <Outlet />
}

export default ProtectedRoute
