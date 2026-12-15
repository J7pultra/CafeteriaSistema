import React, { useEffect, useState } from 'react'
import { Outlet, Link, useLocation } from 'react-router-dom'
import { Coffee, LogIn, Menu, MessageSquare, ShoppingBag, ShoppingCart, X } from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { useCart } from '../../context/CartContext'
import Sidebar from './Sidebar'
import Navbar from './Navbar'
import FloatingChatWidget from '../common/FloatingChatWidget'
import SommelierHighlighter from '../common/SommelierHighlighter'
import CartDrawer from '../common/CartDrawer'
import FlyingCartOverlay from '../common/FlyingCartOverlay'

/**
 * Estructura maestra (shell) de la aplicación que adapta la navegación según el estado
 * de autenticación:
 * - Invitado (`!isAuthenticated`): cabecera superior fija con acceso a menú, drawer de carrito,
 *   chat asistente e inicio de sesión.
 * - Autenticado: barra lateral colapsable (`Sidebar`), barra superior (`Navbar`) y área principal.
 * En ambos modos monta las capas globales (`CartDrawer`, `FlyingCartOverlay`, `FloatingChatWidget`
 * y `SommelierHighlighter`) junto al `<Outlet />` de React Router.
 */
export const Layout: React.FC = () => {
  const { isAuthenticated } = useAuth()
  const { totalCount, openCart, lastAddedAt } = useCart()
  const location = useLocation()
  // Estado de colapso de la barra lateral en escritorio
  const [isSidebarCollapsed, setIsSidebarCollapsed] = useState(false)
  // Controla la apertura del drawer lateral en pantallas móviles
  const [isMobileSidebarOpen, setIsMobileSidebarOpen] = useState(false)
  // Controla el menú desplegable móvil en modo invitado
  const [isGuestMenuOpen, setIsGuestMenuOpen] = useState(false)
  // Activa animación de rebote en el botón de carrito para invitados tras agregar un producto
  const [guestCartBump, setGuestCartBump] = useState(false)

  // Cierra menús móviles al navegar entre rutas
  useEffect(() => {
    setIsMobileSidebarOpen(false)
    setIsGuestMenuOpen(false)
  }, [location.pathname])

  // Dispara brevemente la animación `cart-bump` cuando cambia la marca temporal de adición al carrito
  useEffect(() => {
    if (lastAddedAt > 0) {
      setGuestCartBump(true)
      const timer = window.setTimeout(() => setGuestCartBump(false), 600)
      return () => window.clearTimeout(timer)
    }
  }, [lastAddedAt])

  if (!isAuthenticated) {
    return (
      <div style={{ minHeight: '100vh', backgroundColor: 'var(--bg-primary)', overflowX: 'hidden' }}>
        {/* Cabecera superior fija y responsiva para visitantes no autenticados */}
        <header className="guest-header">
          {/* Marca institucional con enlace directo al catálogo público */}
          <Link to="/store" className="nav-link-animated guest-brand">
            <div
              className="brand-icon"
              style={{
                width: '38px',
                height: '38px',
                backgroundColor: 'var(--accent-gold)',
                color: '#1a120c',
              }}
            >
              <Coffee size={22} />
            </div>
            <div style={{ minWidth: 0 }}>
              <div className="guest-brand-title">CafeteriaHuertas</div>
              <div className="guest-brand-subtitle">Cafetería de Especialidad</div>
            </div>
          </Link>

          {/* Navegación escritorio de invitado */}
          <nav className="guest-nav-desktop">
            <Link
              to="/store"
              className="nav-link-animated"
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: '6px',
                textDecoration: 'none',
                color: location.pathname === '/store' || location.pathname === '/' ? 'var(--accent-gold)' : 'var(--text-secondary)',
                fontWeight: 600,
                fontSize: '0.9rem',
              }}
            >
              <ShoppingBag size={17} />
              <span>Menú</span>
            </Link>

            <button
              type="button"
              onClick={openCart}
              data-testid="guest-cart-link"
              className={`nav-link-animated ${guestCartBump ? 'cart-bump' : ''}`}
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: '6px',
                color: location.pathname === '/carritocliente' ? 'var(--accent-gold)' : 'var(--text-secondary)',
                fontWeight: 600,
                fontSize: '0.9rem',
                position: 'relative',
              }}
            >
              <ShoppingCart size={17} />
              <span>Mi Carrito</span>
              {totalCount > 0 && (
                <span
                  key={totalCount}
                  className="badge-pop"
                  style={{
                    backgroundColor: 'var(--accent-gold)',
                    color: '#1a120c',
                    borderRadius: '9999px',
                    padding: '1px 6px',
                    fontSize: '0.72rem',
                    fontWeight: 800,
                  }}
                >
                  {totalCount}
                </span>
              )}
            </button>

            <Link
              to="/chat"
              className="nav-link-animated"
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: '6px',
                textDecoration: 'none',
                color: location.pathname === '/chat' ? 'var(--accent-gold)' : 'var(--text-secondary)',
                fontWeight: 600,
                fontSize: '0.9rem',
              }}
            >
              <MessageSquare size={17} />
              <span>Asistente</span>
            </Link>

            <Link
              to="/login"
              className="btn btn-secondary btn-sm"
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: '6px',
                padding: '8px 16px',
              }}
            >
              <LogIn size={15} />
              <span>Iniciar Sesión</span>
            </Link>
          </nav>

          {/* Acciones compactas en móvil: botón de carrito + menú hamburguesa */}
          <div className="guest-mobile-actions">
            <button
              type="button"
              onClick={openCart}
              aria-label="Abrir carrito"
              className={`btn btn-secondary btn-sm ${guestCartBump ? 'cart-bump' : ''}`}
              style={{ position: 'relative', padding: '7px 10px' }}
            >
              <ShoppingCart size={17} />
              {totalCount > 0 && (
                <span
                  style={{
                    backgroundColor: 'var(--accent-gold)',
                    color: '#1a120c',
                    borderRadius: '9999px',
                    padding: '0 5px',
                    fontSize: '0.7rem',
                    fontWeight: 800,
                  }}
                >
                  {totalCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => setIsGuestMenuOpen((prev) => !prev)}
              aria-label={isGuestMenuOpen ? 'Cerrar menú' : 'Abrir menú'}
              aria-expanded={isGuestMenuOpen}
              className="btn btn-secondary btn-sm"
              style={{ padding: '7px 10px' }}
            >
              {isGuestMenuOpen ? <X size={18} /> : <Menu size={18} />}
            </button>
          </div>
        </header>

        {/* Menú desplegable móvil para visitantes */}
        {isGuestMenuOpen && (
          <div className="guest-mobile-menu">
            <Link
              to="/store"
              className={`guest-mobile-link ${location.pathname === '/store' || location.pathname === '/' ? 'active' : ''}`}
              onClick={() => setIsGuestMenuOpen(false)}
            >
              <ShoppingBag size={17} />
              <span>Menú de Cafetería</span>
            </Link>
            <button
              type="button"
              className="guest-mobile-link"
              onClick={() => {
                setIsGuestMenuOpen(false)
                openCart()
              }}
            >
              <ShoppingCart size={17} />
              <span>Mi Carrito {totalCount > 0 ? `(${totalCount})` : ''}</span>
            </button>
            <Link
              to="/chat"
              className={`guest-mobile-link ${location.pathname === '/chat' ? 'active' : ''}`}
              onClick={() => setIsGuestMenuOpen(false)}
            >
              <MessageSquare size={17} />
              <span>Asistente IA</span>
            </Link>
            <Link
              to="/login"
              className="btn btn-primary"
              style={{ width: '100%', marginTop: '6px' }}
              onClick={() => setIsGuestMenuOpen(false)}
            >
              <LogIn size={16} />
              <span>Iniciar Sesión</span>
            </Link>
          </div>
        )}

        {/* Contenido principal con transición animada por cambio de ruta */}
        <main className="guest-main">
          <div key={location.pathname} className="page-transition-enter">
            <Outlet />
          </div>
        </main>

        {/* Capas globales flotantes (carrito, animación de vuelo, chat y resaltador Sommelier) */}
        <CartDrawer />
        <FlyingCartOverlay />
        <FloatingChatWidget />
        <SommelierHighlighter />
      </div>
    )
  }

  return (
    <div className="app-container">
      {/* Navegación lateral adaptativa para escritorio y móvil */}
      <Sidebar
        isCollapsed={isSidebarCollapsed}
        onToggleCollapse={() => setIsSidebarCollapsed((prev) => !prev)}
        isMobileOpen={isMobileSidebarOpen}
        onCloseMobile={() => setIsMobileSidebarOpen(false)}
      />

      {/* Columna principal: barra superior contextual y vista activa de ruta */}
      <div className="main-content">
        <Navbar onOpenMobileMenu={() => setIsMobileSidebarOpen(true)} />
        <main className="page-container">
          <div key={location.pathname} className="page-transition-enter">
            <Outlet />
          </div>
        </main>
      </div>

      {/* Capas globales flotantes compartidas */}
      <CartDrawer />
      <FlyingCartOverlay />
      <FloatingChatWidget />
      <SommelierHighlighter />
    </div>
  )
}

export default Layout
