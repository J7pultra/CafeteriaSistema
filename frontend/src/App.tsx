import React from 'react'
import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom'
import { AuthProvider } from './context/AuthContext'
import { CartProvider } from './context/CartContext'
import Layout from './components/layout/Layout'
import ProtectedRoute from './components/layout/ProtectedRoute'
import LoginPage from './pages/LoginPage'
import DashboardPage from './pages/DashboardPage'
import CatalogPage from './pages/CatalogPage'
import OrdersPage from './pages/OrdersPage'
import CustomersPage from './pages/CustomersPage'
import BaristasPage from './pages/BaristasPage'
import AuditLogsPage from './pages/AuditLogsPage'
import CustomerStorePage from './pages/CustomerStorePage'
import CustomerOrdersPage from './pages/CustomerOrdersPage'
import CustomerCartPage from './pages/CustomerCartPage'
import ChatPage from './pages/ChatPage'
import RouteSeo from './components/common/RouteSeo'
import { useAuth } from './context/AuthContext'
import { getDefaultRouteForRoles } from './utils/roleRouting'

/**
 * Componente de enrutamiento inicial (`/`) según el rol del usuario autenticado.
 *
 * Redirige automáticamente al personal operativo a su vista principal
 * (`ROLE_ADMIN` -> `/dashboard`, `ROLE_BARISTA` -> `/orders`) y muestra la tienda pública
 * (`CustomerStorePage`) a clientes o visitantes anónimos.
 */
const RootRedirect: React.FC = () => {
  const { user, isAuthenticated } = useAuth()

  // Paso 1: Evaluar sesión activa y prioridad jerárquica de roles administrativos/operativos
  if (isAuthenticated && user) {
    const target = getDefaultRouteForRoles(user.roles)
    if (target !== '/store') {
      return <Navigate to={target} replace />
    }
  }

  // Paso 2: Visitantes sin sesión o clientes estándar aterrizan en el escaparate de la tienda
  return <CustomerStorePage />
}

/**
 * Componente raíz de la aplicación React.
 *
 * Envuelve el enrutador (`BrowserRouter`) con los proveedores globales de autenticación
 * (`AuthProvider`) y carrito de compras (`CartProvider`), aplicando control de acceso
 * basado en roles (RBAC) y permisos (PBAC) mediante `ProtectedRoute`.
 */
export const App: React.FC = () => {
  return (
    <AuthProvider>
      <CartProvider>
        <BrowserRouter>
          <RouteSeo />
          <Routes>
          {/* Ruta pública de inicio de sesión y registro fuera del Layout principal */}
          <Route path="/login" element={<LoginPage />} />

          {/* Layout principal con barra lateral, cabecera, carrito flotante y Sommelier AI */}
          <Route element={<Layout />}>
            {/* Rutas públicas para visitantes y clientes (bloqueadas para personal operativo Barista/Admin) */}
            <Route path="/" element={<RootRedirect />} />
            <Route element={<ProtectedRoute requireAuth={false} customerOnly />}>
              <Route path="/store" element={<CustomerStorePage />} />
              <Route path="/carritocliente" element={<CustomerCartPage />} />
            </Route>
            <Route path="/chat" element={<ChatPage />} />

            {/* Rutas protegidas para clientes autenticados */}
            <Route element={<ProtectedRoute customerOnly />}>
              <Route path="/my-orders" element={<CustomerOrdersPage />} />
            </Route>

            {/* Rutas operativas para personal Barista y Administrador */}
            <Route element={<ProtectedRoute requiredRole="ROLE_BARISTA" />}>
              <Route path="/orders" element={<OrdersPage />} />
              <Route path="/catalog" element={<CatalogPage />} />
            </Route>

            {/* Rutas exclusivas de administración del negocio */}
            <Route element={<ProtectedRoute requiredRole="ROLE_ADMIN" />}>
              <Route path="/dashboard" element={<DashboardPage />} />
              <Route path="/customers" element={<CustomersPage />} />
              <Route path="/baristas" element={<BaristasPage />} />
            </Route>

            {/* Ruta protegida por permiso granular PBAC (requiere AUDIT_READ) */}
            <Route element={<ProtectedRoute requiredPermission="AUDIT_READ" />}>
              <Route path="/audit-logs" element={<AuditLogsPage />} />
            </Route>
          </Route>  

          {/* Redirección comodín para rutas inexistentes hacia la raíz */}
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
    </CartProvider>
  </AuthProvider>
  )
}

export default App
