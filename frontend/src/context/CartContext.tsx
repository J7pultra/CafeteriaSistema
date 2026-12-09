import React, { createContext, useContext, useState, useEffect, useMemo, useCallback, useRef } from 'react'
import { AuthContext } from './AuthContext'

/**
 * Representación normalizada de un producto dentro del carrito de compras.
 * Unifica propiedades provenientes del catálogo REST y de payloads emitidos por herramientas MCP.
 */
export interface CartProduct {
  id: number
  sku: string
  name: string
  price: number
  unitPrice?: number
  description?: string
  stockQuantity?: number
  category?: string
  roastLevel?: string
  origin?: string
  flavorNotes?: string
  active?: boolean
  imageUrl?: string
}

/**
 * Línea individual del carrito formada por el producto normalizado y su cantidad solicitada.
 */
export interface CartItem {
  product: CartProduct
  quantity: number
}

/**
 * Contrato público del contexto del carrito (`CartContext`).
 * Gestiona estado persistente por usuario, drawer lateral, animaciones y eventos de Sommelier AI.
 */
interface CartContextType {
  cart: CartItem[]
  isCartOpen: boolean
  setIsCartOpen: (open: boolean) => void
  openCart: () => void
  closeCart: () => void
  addToCart: (productOrPayload: any, quantity?: number) => void
  removeFromCart: (productId: number) => void
  updateQuantity: (productId: number, delta: number) => void
  clearCart: () => void
  subtotal: number
  totalCount: number
  lastAddedAt: number
  lastAddedProductId: number | null
  triggerFlyToCart: (sourceEl?: HTMLElement | null, imageUrl?: string, label?: string) => void
}

const CartContext = createContext<CartContextType | undefined>(undefined)

const LEGACY_CART_STORAGE_KEY = 'coffee_cart'

/**
 * Calcula la clave de `localStorage` aislada por cuenta (`coffee_cart:<username>` o `coffee_cart:guest`).
 */
const getCartStorageKey = (username?: string | null): string =>
  username ? `coffee_cart:${username}` : 'coffee_cart:guest'

/**
 * Lee de forma segura el arreglo de ítems del carrito desde `localStorage`.
 * Devuelve un arreglo vacío ante JSON corrupto o entornos sin almacenamiento disponible.
 */
const readStoredCart = (storageKey: string): CartItem[] => {
  try {
    const saved = localStorage.getItem(storageKey)
    if (saved) {
      const parsed = JSON.parse(saved)
      return Array.isArray(parsed) ? parsed : []
    }
  } catch {
    // Ignorar errores de parseo JSON en almacenamiento corrupto
  }
  return []
}

/**
 * Proveedor global del carrito de compras con aislamiento multi-usuario en `localStorage`,
 * límites por stock disponible, partículas visuales hacia el carrito y puente de eventos
 * con el asistente Sommelier AI (`sommelier:add-to-cart`, `sommelier:open-cart`, `sommelier:close-cart`).
 */
export const CartProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const authCtx = useContext(AuthContext)
  const storageKey = getCartStorageKey(authCtx?.user?.username)
  const loadedKeyRef = useRef<string>(storageKey)

  const [cart, setCart] = useState<CartItem[]>(() => readStoredCart(storageKey))

  const [isCartOpen, setIsCartOpen] = useState(false)
  const [lastAddedAt, setLastAddedAt] = useState<number>(0)
  const [lastAddedProductId, setLastAddedProductId] = useState<number | null>(null)

  /**
   * Emite el evento `cart:fly-item` con las coordenadas de origen para animar la partícula al carrito.
   */
  const triggerFlyToCart = useCallback(
    (sourceEl?: HTMLElement | null, imageUrl?: string, label?: string) => {
      try {
        // Paso 1: Capturar bounding box del elemento origen si existe en el DOM
        const rect = sourceEl?.getBoundingClientRect()
        // Paso 2: Notificar al componente visual encargado de la trayectoria animada
        window.dispatchEvent(
          new CustomEvent('cart:fly-item', {
            detail: {
              startRect: rect
                ? {
                    left: rect.left,
                    top: rect.top,
                    width: rect.width,
                    height: rect.height,
                  }
                : null,
              imageUrl,
              label,
            },
          })
        )
      } catch {
        // Operación segura sin efecto en pruebas sin DOM completo
      }
    },
    []
  )

  // Paso 1: Restablecer carrito de invitado al recibir 'auth:logout' para evitar fugas entre sesiones
  useEffect(() => {
    const handleAuthLogout = () => {
      try {
        localStorage.removeItem(LEGACY_CART_STORAGE_KEY)
        localStorage.removeItem('coffee_cart:guest')
      } catch {
        // Ignorar indisponibilidad de almacenamiento
      }
      setIsCartOpen(false)
      setCart([])
    }

    window.addEventListener('auth:logout', handleAuthLogout)
    return () => {
      window.removeEventListener('auth:logout', handleAuthLogout)
    }
  }, [])

  // Paso 2: Persistir cambios en la clave del usuario activo o recargar carrito al cambiar de cuenta
  useEffect(() => {
    if (loadedKeyRef.current !== storageKey) {
      loadedKeyRef.current = storageKey
      setIsCartOpen(false)
      setCart(readStoredCart(storageKey))
      return
    }
    try {
      localStorage.setItem(storageKey, JSON.stringify(cart))
    } catch {
      // Almacenamiento local no disponible (modo privado o cuota excedida)
    }
  }, [cart, storageKey])

  const openCart = useCallback(() => setIsCartOpen(true), [])
  const closeCart = useCallback(() => setIsCartOpen(false), [])

  /**
   * Agrega un producto al carrito normalizando campos bilingües (ES/EN) y respetando el tope de stock.
   */
  const addToCart = useCallback((productOrPayload: any, quantity: number = 1) => {
    if (!productOrPayload) return

    // Paso 1: Normalizar payload heterogéneo (entidad Product REST o resultado de herramienta MCP)
    const raw = productOrPayload.product || productOrPayload
    const id = Number(raw.id || raw.productId || 1)
    const name = String(raw.name || raw.nombre || 'Café de Especialidad')
    const price = Number(raw.price || raw.precio || raw.unitPrice || 0)
    const sku = String(raw.sku || `COF-${id}`)
    const stockQuantity = Number(raw.stockQuantity || raw.stock || raw.stockDisponible || 50)

    const normalizedProduct: CartProduct = {
      id,
      name,
      price,
      unitPrice: price,
      sku,
      stockQuantity,
      description: raw.description || raw.descripcion || '',
      category: raw.category || raw.categoria || 'SPECIALTY_BEANS',
      roastLevel: raw.roastLevel || raw.tueste || 'MEDIUM',
      origin: raw.origin || raw.origen || 'Origen de la Casa',
      flavorNotes: raw.flavorNotes || raw.notasCata || '',
      imageUrl: raw.imageUrl || raw.image,
      active: true,
    }

    // Paso 2: Registrar marcas de feedback visual para resaltado del badge y tarjeta
    setLastAddedProductId(id)
    setLastAddedAt(Date.now())

    // Paso 3: Acumular cantidad si el producto ya existe o insertarlo limitado por stockQuantity
    setCart((prev) => {
      const existingIndex = prev.findIndex((item) => item.product.id === id)
      if (existingIndex > -1) {
        const currentQty = prev[existingIndex].quantity
        const newQty = Math.min(currentQty + quantity, stockQuantity)
        const updated = [...prev]
        updated[existingIndex] = {
          ...updated[existingIndex],
          quantity: newQty,
        }
        return updated
      }
      return [...prev, { product: normalizedProduct, quantity: Math.min(quantity, stockQuantity) }]
    })

    // Paso 4: Disparar animación de vuelo automáticamente si la tarjeta del producto está en el DOM
    try {
      const cardEl = document.getElementById(`product-card-${id}`)
      if (cardEl) {
        triggerFlyToCart(cardEl, normalizedProduct.imageUrl, name)
      }
    } catch {
      // Operación segura sin efecto si no hay acceso al DOM
    }
  }, [triggerFlyToCart])

  /**
   * Elimina completamente un producto del carrito por su identificador.
   */
  const removeFromCart = useCallback((productId: number) => {
    setCart((prev) => prev.filter((item) => item.product.id !== productId))
  }, [])

  /**
   * Ajusta la cantidad de un ítem existente sumando `delta`, eliminándolo si llega a 0 o menos.
   */
  const updateQuantity = useCallback((productId: number, delta: number) => {
    setCart((prev) =>
      prev
        .map((item) => {
          if (item.product.id === productId) {
            const nextQty = item.quantity + delta
            if (nextQty <= 0) return null
            const maxStock = item.product.stockQuantity || 50
            return {
              ...item,
              quantity: Math.min(nextQty, maxStock),
            }
          }
          return item
        })
        .filter((item): item is CartItem => item !== null)
    )
  }, [])

  /**
   * Vacía todos los artículos del carrito actual.
   */
  const clearCart = useCallback(() => {
    setCart([])
  }, [])

  // Cálculo memorizado de subtotal monetario y conteo total de unidades
  const subtotal = useMemo(() => {
    return cart.reduce((acc, item) => acc + item.product.price * item.quantity, 0)
  }, [cart])

  const totalCount = useMemo(() => {
    return cart.reduce((acc, item) => acc + item.quantity, 0)
  }, [cart])

  // Paso 3: Escuchar eventos personalizados emitidos por el Sommelier AI para co-navegación del carrito
  useEffect(() => {
    const handleCartAdd = (e: any) => {
      const detail = e.detail
      if (detail) {
        const qty = detail.quantity || detail.product?.quantity || 1
        addToCart(detail.product || detail, qty)
      }
    }

    const handleOpenCart = () => setIsCartOpen(true)
    const handleCloseCart = () => setIsCartOpen(false)

    window.addEventListener('sommelier:add-to-cart', handleCartAdd)
    window.addEventListener('sommelier:open-cart', handleOpenCart)
    window.addEventListener('sommelier:close-cart', handleCloseCart)

    return () => {
      window.removeEventListener('sommelier:add-to-cart', handleCartAdd)
      window.removeEventListener('sommelier:open-cart', handleOpenCart)
      window.removeEventListener('sommelier:close-cart', handleCloseCart)
    }
  }, [addToCart])

  return (
    <CartContext.Provider
      value={{
        cart,
        isCartOpen,
        setIsCartOpen,
        openCart,
        closeCart,
        addToCart,
        removeFromCart,
        updateQuantity,
        clearCart,
        subtotal,
        totalCount,
        lastAddedAt,
        lastAddedProductId,
        triggerFlyToCart,
      }}
    >
      {children}
    </CartContext.Provider>
  )
}

/**
 * Hook de acceso al carrito global; exige estar montado dentro de `CartProvider`.
 */
export const useCart = (): CartContextType => {
  const context = useContext(CartContext)
  if (!context) {
    throw new Error('useCart must be used within a CartProvider')
  }
  return context
}

export default CartContext
