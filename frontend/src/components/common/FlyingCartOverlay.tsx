import React, { useEffect, useState } from 'react'
import { ShoppingBag } from 'lucide-react'

/**
 * Representación de una partícula animada que viaja desde el botón de origen
 * hasta el ícono del carrito en la barra de navegación o menú lateral.
 */
interface FlyingParticle {
  id: number
  startX: number
  startY: number
  endX: number
  endY: number
  imageUrl?: string
  active: boolean
}

/**
 * Capa de superposición global (`pointer-events: none`) que escucha el evento
 * personalizado `cart:fly-item` y anima miniaturas de producto hacia el carrito.
 */
export const FlyingCartOverlay: React.FC = () => {
  // Cola de partículas activas en vuelo simultáneo hacia el carrito
  const [particles, setParticles] = useState<FlyingParticle[]>([])

  // Suscripción al bus de eventos del navegador para disparar vuelos al agregar ítems
  useEffect(() => {
    // Calcula coordenadas origen/destino y coordina la transición de doble frame
    const handleFlyItem = (e: Event) => {
      const customEvent = e as CustomEvent<{
        startRect?: { left: number; top: number; width: number; height: number } | null
        imageUrl?: string
      }>
      const startRect = customEvent.detail?.startRect
      if (!startRect) return

      // Localiza el primer botón o enlace visible del carrito como destino de la trayectoria
      const targetEl =
        (document.querySelector('[data-testid="cart-drawer-btn"]') as HTMLElement | null) ||
        (document.querySelector('[data-testid="guest-cart-link"]') as HTMLElement | null) ||
        (document.querySelector('[data-testid="sidebar-cart-link"]') as HTMLElement | null)

      const endRect = targetEl?.getBoundingClientRect()
      const startX = startRect.left + startRect.width / 2 - 20
      const startY = startRect.top + startRect.height / 2 - 20
      const endX = endRect ? endRect.left + endRect.width / 2 - 14 : window.innerWidth - 90
      const endY = endRect ? endRect.top + endRect.height / 2 - 14 : 40

      const id = Date.now() + Math.random()
      const newParticle: FlyingParticle = {
        id,
        startX,
        startY,
        endX,
        endY,
        imageUrl: customEvent.detail?.imageUrl,
        active: false,
      }

      setParticles((prev) => [...prev, newParticle])

      // Doble requestAnimationFrame para garantizar que el navegador pinte el estado inicial antes de activar la transición CSS
      requestAnimationFrame(() => {
        requestAnimationFrame(() => {
          setParticles((prev) =>
            prev.map((p) => (p.id === id ? { ...p, active: true } : p))
          )
        })
      })

      // Limpieza de la partícula tras concluir la transición de 560ms
      window.setTimeout(() => {
        setParticles((prev) => prev.filter((p) => p.id !== id))
      }, 650)
    }

    window.addEventListener('cart:fly-item', handleFlyItem)
    return () => window.removeEventListener('cart:fly-item', handleFlyItem)
  }, [])

  // No renderiza contenedor fijo si no existen partículas en tránsito
  if (particles.length === 0) return null

  return (
    <div
      style={{
        position: 'fixed',
        inset: 0,
        pointerEvents: 'none',
        zIndex: 10050,
      }}
      aria-hidden="true"
    >
      {/* Renderizado de partículas circulares aceleradas por GPU mediante translate3d */}
      {particles.map((p) => (
        <div
          key={p.id}
          style={{
            position: 'fixed',
            top: 0,
            left: 0,
            width: '40px',
            height: '40px',
            borderRadius: '50%',
            overflow: 'hidden',
            backgroundColor: 'var(--accent-gold)',
            border: '2px solid #fff',
            boxShadow: '0 8px 24px rgba(212, 163, 115, 0.75)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            color: '#140e0a',
            transform: p.active
              ? `translate3d(${p.endX}px, ${p.endY}px, 0) scale(0.35) rotate(18deg)`
              : `translate3d(${p.startX}px, ${p.startY}px, 0) scale(1.1) rotate(-6deg)`,
            opacity: p.active ? 0.15 : 1,
            transition:
              'transform 0.56s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.56s ease-in',
            willChange: 'transform, opacity',
          }}
        >
          {p.imageUrl ? (
            <img
              src={p.imageUrl}
              alt=""
              style={{ width: '100%', height: '100%', objectFit: 'cover' }}
            />
          ) : (
            <ShoppingBag size={18} />
          )}
        </div>
      ))}
    </div>
  )
}

export default FlyingCartOverlay
