import React, { useEffect, useState } from 'react'
import {
  ShoppingBag,
  Plus,
  Minus,
  Search,
  Filter,
  Coffee,
  Clock,
  MapPin,
} from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { useCart } from '../context/CartContext'
import productService from '../services/productService'
import customerService from '../services/customerService'
import { CategoryBadge, TierBadge } from '../components/common/Badge'
import LoadingSpinner from '../components/common/LoadingSpinner'
import Alert from '../components/common/Alert'
import { DEFAULT_COFFEE_THUMB, handleProductImageError } from '../utils/imageFallback'
import type {
  Product,
  Customer,
  CustomerTier,
  ProductCategory,
} from '../types'

const TIER_DISCOUNTS: Record<CustomerTier, number> = {
  BRONZE: 0.0,
  SILVER: 0.05,
  GOLD: 0.1,
  PLATINUM: 0.15,
}

/** Opciones de filtro por categoría mostradas sobre el menú público en tienda. */
const CATEGORY_FILTER_OPTIONS: { value: ProductCategory | 'ALL'; label: string }[] = [
  { value: 'ALL', label: 'Todas las Categorías' },
  { value: 'HOT_BEVERAGES', label: 'Bebidas Calientes' },
  { value: 'COLD_BEVERAGES', label: 'Bebidas Frías' },
  { value: 'BAKERY', label: 'Repostería' },
  { value: 'BREAKFAST', label: 'Desayunos' },
  { value: 'SNACKS', label: 'Snacks' },
  { value: 'OTHER', label: 'Otros' },
]

/**
 * Escaparate público de productos y tienda en línea para clientes (`/store`).
 * Integra filtros por búsqueda/categoría, descuentos por nivel de lealtad y animación visual de vuelo al carrito.
 */
export const CustomerStorePage: React.FC = () => {
  const { user } = useAuth()
  const {
    cart,
    addToCart,
    updateQuantity,
    openCart,
    lastAddedAt,
    lastAddedProductId,
    triggerFlyToCart,
  } = useCart()
  const [products, setProducts] = useState<Product[]>([])
  const [customer, setCustomer] = useState<Customer | null>(null)
  const [loading, setLoading] = useState(true)
  const [search, setSearch] = useState('')
  const [categoryFilter, setCategoryFilter] = useState<string>('ALL')
  const [error, setError] = useState<string | null>(null)
  const [cartBumpActive, setCartBumpActive] = useState(false)
  const [justAddedMap, setJustAddedMap] = useState<Record<number, number>>({})
  const [settledIds, setSettledIds] = useState<Record<number, boolean>>({})

  useEffect(() => {
    if (lastAddedAt > 0) {
      setCartBumpActive(true)
      const addedId = lastAddedProductId
      if (addedId) {
        setSettledIds((prev) => (prev[addedId] ? prev : { ...prev, [addedId]: true }))
        setJustAddedMap((prev) => ({ ...prev, [addedId]: lastAddedAt }))
      }
      const timer = window.setTimeout(() => {
        setCartBumpActive(false)
        if (addedId) {
          setJustAddedMap((prev) => {
            if (prev[addedId] !== lastAddedAt) return prev
            const next = { ...prev }
            delete next[addedId]
            return next
          })
        }
      }, 720)
      return () => window.clearTimeout(timer)
    }
  }, [lastAddedAt, lastAddedProductId])

  /** Dispara la partícula visual hacia el carrito y añade una unidad del producto seleccionado. */
  const handleAnimatedAdd = (p: Product, e: React.MouseEvent<HTMLElement>) => {
    triggerFlyToCart(e.currentTarget, p.imageUrl, p.name)
    addToCart(p, 1)
  }

  useEffect(() => {
    const loadStoreData = async () => {
      setLoading(true)
      try {
        const prodRes = await productService.getProducts(0, 100).catch(() => ({
          content: [] as Product[],
        }))
        setProducts(prodRes?.content?.filter((p) => p.active) ?? [])

        if (user) {
          const custRes = await customerService.getMyProfile().catch(() => null)
          setCustomer(custRes)
        } else {
          setCustomer(null)
        }
      } catch {
        setError('No se pudo cargar la información del menú.')
        setProducts([])
      } finally {
        setLoading(false)
      }
    }

    loadStoreData()
  }, [user])

  const discountRate = customer ? TIER_DISCOUNTS[customer.tier] : 0
  const totalCartCount = cart.reduce((sum, item) => sum + item.quantity, 0)

  const filteredProducts = products.filter((p) => {
    const matchesSearch =
      p.name.toLowerCase().includes(search.toLowerCase()) ||
      p.sku.toLowerCase().includes(search.toLowerCase()) ||
      (p.description && p.description.toLowerCase().includes(search.toLowerCase()))
    const matchesCat = categoryFilter === 'ALL' || p.category === categoryFilter
    return matchesSearch && matchesCat
  })

  if (loading) return <LoadingSpinner label="Cargando menú de cafetería..." />

  return (
    <div style={{ position: 'relative' }}>
      {/* Header & Loyalty Status */}
      <div
        className="card"
        style={{
          marginBottom: '28px',
          backgroundColor: 'var(--bg-secondary)',
          border: '1px solid var(--border-color)',
          boxShadow: 'var(--shadow-sm)',
        }}
      >
        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            flexWrap: 'wrap',
            gap: '20px',
          }}
        >
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '12px', marginBottom: '6px' }}>
              <h1 className="page-title" style={{ margin: 0 }}>
                Menú de Cafetería
              </h1>
              {customer && <TierBadge tier={customer.tier} />}
            </div>
            <p style={{ margin: 0, color: 'var(--text-secondary)', fontSize: '0.9rem' }}>
              {customer ? (
                <>
                  Bienvenido,{' '}
                  <strong style={{ color: 'var(--text-primary)' }}>
                    {customer.firstName} {customer.lastName}
                  </strong>
                  . Disfruta de nuestras bebidas y repostería con beneficios de cliente frecuente.
                </>
              ) : (
                <>Bebidas calientes, frías y repostería artesanal preparadas al momento.</>
              )}
            </p>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: '16px', flexWrap: 'wrap' }}>
            {customer && (
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: '20px',
                  backgroundColor: 'rgba(0,0,0,0.3)',
                  padding: '8px 16px',
                  borderRadius: 'var(--radius-md)',
                  border: '1px solid var(--border-color)',
                }}
              >
                <div style={{ textAlign: 'right' }}>
                  <div style={{ fontSize: '0.7rem', textTransform: 'uppercase', color: 'var(--text-muted)', letterSpacing: '0.06em' }}>
                    Puntos Lealtad
                  </div>
                  <div style={{ fontSize: '1.15rem', fontWeight: 700, color: 'var(--accent-gold)' }}>
                    {customer.loyaltyPoints} pts
                  </div>
                </div>

                <div style={{ width: '1px', height: '28px', backgroundColor: 'var(--border-color)' }} />

                <div>
                  <div style={{ fontSize: '0.7rem', textTransform: 'uppercase', color: 'var(--text-muted)', letterSpacing: '0.06em' }}>
                    Beneficio
                  </div>
                  <div style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--accent-green)' }}>
                    {discountRate > 0 ? `${discountRate * 100}% Descuento` : 'Estándar'}
                  </div>
                </div>
              </div>
            )}

            {/* Cart Button */}
            <button
              onClick={openCart}
              className={`btn btn-primary ${cartBumpActive ? 'cart-bump' : ''}`}
              style={{ position: 'relative', display: 'flex', alignItems: 'center', gap: '8px' }}
              data-testid="cart-drawer-btn"
            >
              <ShoppingBag size={18} />
              <span>Mi Carrito</span>
              {totalCartCount > 0 && (
                <span
                  key={totalCartCount}
                  className={cartBumpActive ? 'badge-pop' : ''}
                  style={{
                    backgroundColor: 'var(--accent-red)',
                    color: '#fff',
                    borderRadius: '50%',
                    padding: '2px 7px',
                    fontSize: '0.75rem',
                    fontWeight: 800,
                  }}
                >
                  {totalCartCount}
                </span>
              )}
            </button>
          </div>
        </div>
      </div>

      {error && <Alert type="error" message={error} onClose={() => setError(null)} />}

      {/* Filter and Search Bar */}
      <div
        style={{
          display: 'flex',
          gap: '16px',
          marginBottom: '24px',
          flexWrap: 'wrap',
          alignItems: 'center',
          backgroundColor: 'var(--bg-card)',
          padding: '16px 20px',
          borderRadius: 'var(--radius-md)',
          border: '1px solid var(--border-color)',
        }}
      >
        <div className="responsive-search-wrap">
          <Search
            size={18}
            color="var(--text-muted)"
            style={{ position: 'absolute', left: '12px', top: '12px' }}
          />
          <input
            type="text"
            aria-label="Buscar producto por nombre o descripción"
            className="form-input"
            style={{ paddingLeft: '40px', width: '100%' }}
            placeholder="Buscar por nombre o descripción..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: '10px', flex: '0 1 auto', minWidth: 0, maxWidth: '100%' }}>
          <Filter size={18} color="var(--accent-gold)" style={{ flexShrink: 0 }} />
          <select
            aria-label="Filtrar productos por categoría"
            className="form-select"
            style={{ maxWidth: '100%' }}
            value={categoryFilter}
            onChange={(e) => setCategoryFilter(e.target.value)}
          >
            {CATEGORY_FILTER_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </div>
      </div>

      {/* Products Grid */}
      <div className="products-store-grid">
        {filteredProducts.length === 0 ? (
          <div
            className="card"
            style={{
              gridColumn: '1 / -1',
              textAlign: 'center',
              padding: '60px 20px',
            }}
          >
            <Coffee size={48} color="var(--accent-gold)" style={{ margin: '0 auto 16px', opacity: 0.5 }} />
            <h3 style={{ color: 'var(--text-primary)', marginBottom: '8px' }}>
              No hay productos disponibles en esta selección
            </h3>
            <p style={{ color: 'var(--text-muted)', maxWidth: '420px', margin: '0 auto' }}>
              El catálogo se encuentra limpio y listo para el registro de nuevos productos desde el panel de administración.
            </p>
          </div>
        ) : (
          filteredProducts.map((p, idx) => {
            const unitPrice = Number(p.unitPrice ?? p.price ?? 0)
            const inCart = cart.find((item) => item.product.id === p.id)
            const isOutOfStock = p.stockQuantity <= 0
            const flashKey = justAddedMap[p.id]
            const isRecentlyAdded = Boolean(flashKey)
            const staggerClass = `stagger-${Math.min(idx + 1, 12)}`
            const hasSettled = Boolean(settledIds[p.id] || inCart)
            const thumb = p.imageUrl || DEFAULT_COFFEE_THUMB

            return (
              <div
                key={p.id}
                id={`product-card-${p.id}`}
                data-sommelier-id={`product-card-${p.id}`}
                className={`card ${isRecentlyAdded ? 'card-added-flash' : hasSettled ? '' : `animate-stagger ${staggerClass}`} product-card-interactive`}
                style={{
                  opacity: 1,
                  border: inCart ? '1px solid var(--accent-gold)' : '1px solid var(--border-color)',
                  backgroundColor: 'var(--bg-card)',
                }}
              >
                {flashKey && (
                  <span key={flashKey} className="floating-plus-one">
                    +1 Al carrito
                  </span>
                )}
                <div>
                  <div className="product-card-media">
                    <img
                      src={thumb}
                      alt={p.name}
                      loading="lazy"
                      decoding="async"
                      onError={handleProductImageError}
                      className="product-thumb-img"
                      style={{
                        width: '100%',
                        height: '100%',
                        objectFit: 'cover',
                        display: 'block',
                      }}
                    />
                  </div>

                  <div
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      alignItems: 'center',
                      gap: '8px',
                      marginBottom: '12px',
                    }}
                  >
                    <CategoryBadge category={p.category} />
                    <span
                      style={{
                        fontSize: '0.75rem',
                        fontWeight: 600,
                        color: isOutOfStock ? 'var(--accent-red)' : 'var(--text-muted)',
                      }}
                    >
                      {isOutOfStock ? 'AGOTADO' : `${p.stockQuantity} uds disponibles`}
                    </span>
                  </div>

                  <h3
                    className="line-clamp-2"
                    style={{
                      fontFamily: 'var(--font-serif)',
                      fontSize: '1.2rem',
                      fontWeight: 600,
                      color: 'var(--text-primary)',
                      marginBottom: '8px',
                      minHeight: '3.1rem',
                    }}
                  >
                    {p.name}
                  </h3>

                  <p
                    className="line-clamp-2"
                    style={{
                      fontSize: '0.84rem',
                      color: 'var(--text-secondary)',
                      lineHeight: '1.45',
                      marginBottom: '16px',
                      minHeight: '2.45rem',
                    }}
                  >
                    {p.description || 'Producto preparado con ingredientes selectos de la más alta calidad.'}
                  </p>
                </div>

                <div
                  style={{
                    borderTop: '1px solid var(--border-color)',
                    paddingTop: '14px',
                    marginTop: 'auto',
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                  }}
                >
                  <div>
                    <div style={{ fontSize: '0.72rem', color: 'var(--text-muted)' }}>Precio unitario</div>
                    <div
                      style={{
                        fontSize: '1.3rem',
                        fontWeight: 800,
                        color: 'var(--text-primary)',
                      }}
                    >
                      ${unitPrice.toFixed(2)}
                    </div>
                  </div>

                  {inCart ? (
                    <div
                      className="badge-pop"
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: '8px',
                        backgroundColor: 'rgba(212, 163, 115, 0.15)',
                        padding: '4px 8px',
                        borderRadius: 'var(--radius-sm)',
                      }}
                    >
                      <button
                        onClick={() => updateQuantity(p.id, -1)}
                        className="btn btn-secondary btn-sm"
                        style={{ padding: '4px 8px' }}
                      >
                        <Minus size={14} />
                      </button>
                      <span
                        key={inCart.quantity}
                        className="badge-pop"
                        style={{ fontWeight: 700, minWidth: '20px', textAlign: 'center' }}
                      >
                        {inCart.quantity}
                      </span>
                      <button
                        onClick={(e) => {
                          triggerFlyToCart(e.currentTarget, p.imageUrl, p.name)
                          updateQuantity(p.id, 1)
                        }}
                        className="btn btn-secondary btn-sm"
                        style={{ padding: '4px 8px' }}
                        disabled={inCart.quantity >= p.stockQuantity}
                      >
                        <Plus size={14} />
                      </button>
                    </div>
                  ) : (
                    <button
                      onClick={(e) => handleAnimatedAdd(p, e)}
                      disabled={isOutOfStock}
                      className="btn btn-primary"
                      style={{
                        padding: '8px 14px',
                        fontSize: '0.85rem',
                        display: 'flex',
                        alignItems: 'center',
                        gap: '6px',
                      }}
                    >
                      <ShoppingBag size={15} />
                      {isOutOfStock ? 'Sin Stock' : 'Agregar'}
                    </button>
                  )}
                </div>
              </div>
            )
          })
        )}
      </div>

      {/* Información local, horarios de atención y preguntas frecuentes orientadas a SEO/GEO */}
      <section
        aria-label="Horarios de atención y preguntas frecuentes"
        className="card"
        style={{
          marginTop: '32px',
          padding: '24px',
          backgroundColor: 'var(--bg-card)',
          border: '1px solid var(--border-color)',
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(260px, 1fr))',
          gap: '24px',
        }}
      >
        <div>
          <h2
            style={{
              fontFamily: 'var(--font-serif)',
              fontSize: '1.2rem',
              fontWeight: 600,
              color: 'var(--text-primary)',
              marginBottom: '12px',
              display: 'flex',
              alignItems: 'center',
              gap: '8px',
            }}
          >
            <Clock size={18} style={{ color: 'var(--accent-gold)' }} />
            Horarios de Atención y Ubicación
          </h2>
          <p style={{ fontSize: '0.88rem', color: 'var(--text-secondary)', lineHeight: 1.6, marginBottom: '10px' }}>
            Preparamos café de especialidad, bebidas calientes, opciones frías y repostería artesanal al momento.
          </p>
          <ul style={{ listStyle: 'none', padding: 0, margin: 0, fontSize: '0.86rem', color: 'var(--text-primary)', display: 'flex', flexDirection: 'column', gap: '6px' }}>
            <li><strong>Lunes a Viernes:</strong> 07:00 – 22:00</li>
            <li><strong>Sábados y Domingos:</strong> 08:00 – 21:00</li>
            <li style={{ display: 'flex', alignItems: 'center', gap: '6px', color: 'var(--text-muted)', marginTop: '4px' }}>
              <MapPin size={15} style={{ color: 'var(--accent-gold)', flexShrink: 0 }} />
              CafeteriaHuertas · Antonio Vega Muñoz, 010101 Cuenca, Ecuador
            </li>
          </ul>
        </div>

        <div>
          <h2
            style={{
              fontFamily: 'var(--font-serif)',
              fontSize: '1.2rem',
              fontWeight: 600,
              color: 'var(--text-primary)',
              marginBottom: '12px',
            }}
          >
            Preguntas Frecuentes
          </h2>
          <div style={{ display: 'flex', flexDirection: 'column', gap: '10px', fontSize: '0.85rem' }}>
            <div>
              <h3 style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--accent-gold)', marginBottom: '2px' }}>
                ¿Qué vende CafeteriaHuertas en Cuenca y a qué precio?
              </h3>
              <p style={{ color: 'var(--text-secondary)', margin: 0, lineHeight: 1.5 }}>
                Vendemos café de especialidad, bebidas calientes (Cappuccino Tradicional $3.50, Espresso Doble de Especialidad $2.75), bebidas frías, repostería artesanal (Croissant Artesanal $2.75), desayunos y snacks con precios en vivo.
              </p>
            </div>
            <div>
              <h3 style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--accent-gold)', marginBottom: '2px' }}>
                ¿Ofrecen envíos a domicilio o solo retiro en barra?
              </h3>
              <p style={{ color: 'var(--text-secondary)', margin: 0, lineHeight: 1.5 }}>
                Actualmente los pedidos realizados en la tienda en línea se preparan para retiro en barra y consumo en el local (Antonio Vega Muñoz, 010101 Cuenca); no contamos con envío a domicilio propio.
              </p>
            </div>
            <div>
              <h3 style={{ fontSize: '0.9rem', fontWeight: 600, color: 'var(--accent-gold)', marginBottom: '2px' }}>
                ¿Qué métodos de pago aceptan para pedidos online?
              </h3>
              <p style={{ color: 'var(--text-secondary)', margin: 0, lineHeight: 1.5 }}>
                CafeteriaHuertas acepta pago en efectivo, tarjeta o transferencia bancaria al confirmar tu carrito, con acumulación automática de puntos de lealtad.
              </p>
            </div>
          </div>
        </div>
      </section>
    </div>
  )
}

export default CustomerStorePage
