import React from 'react'
import { Navigate, Outlet } from 'react-router-dom'
import { useAuth } from '../../context/AuthContext'
import LoadingSpinner from '../common/LoadingSpinner'

interface ProtectedRouteProps {
  requiredRole?: string
  requiredPermission?: string
}

export const ProtectedRoute: React.FC<ProtectedRouteProps> = ({
  requiredRole,
  requiredPermission,
}) => {
  const { isAuthenticated, isLoading, hasRole, hasPermission } = useAuth()

  if (isLoading) {
    return <LoadingSpinner label="Verificando sesión segura..." />
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace />
  }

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

  if (requiredRole && !hasRole(requiredRole)) {
    if (hasRole('ROLE_CUSTOMER') || !hasRole('ROLE_ADMIN')) {
      return <Navigate to="/store" replace />
    }
    return (
      <div style={{ padding: '40px', textAlign: 'center' }}>
        <h2 style={{ color: 'var(--accent-red)', marginBottom: '12px' }}>Acceso Restringido</h2>
        <p style={{ color: 'var(--text-muted)' }}>
          Tu cuenta no cuenta con los privilegios requeridos ({requiredRole}) para acceder a este módulo.
        </p>
      </div>
    )
  }

  return <Outlet />
}

export default ProtectedRoute
