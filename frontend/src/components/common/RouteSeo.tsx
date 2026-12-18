import React, { useEffect } from 'react'
import { useLocation } from 'react-router-dom'

const SITE_ORIGIN = 'https://cafeteriahuertas.vercel.app'

interface RouteSeoConfig {
  title: string
  description: string
  canonicalPath: string
  indexable: boolean
}

const DEFAULT_SEO: RouteSeoConfig = {
  title: 'CafeteriaHuertas (Cafetería Huertas) — Cafetería en Cuenca y Pedidos Online',
  description:
    'CafeteriaHuertas (Cafetería Huertas) en Antonio Vega Muñoz, Cuenca. Cafetería de especialidad, bebidas calientes, frías, repostería artesanal, desayunos, snacks y pedidos en línea.',
  canonicalPath: '/',
  indexable: true,
}

const ROUTE_SEO_MAP: Record<string, RouteSeoConfig> = {
  '/': DEFAULT_SEO,
  '/store': {
    title: 'Menú y Pedidos Online | CafeteriaHuertas Cuenca',
    description:
      'Explora el menú completo de CafeteriaHuertas (Antonio Vega Muñoz, Cuenca): bebidas calientes, café frío, repostería artesanal, desayunos y snacks con pedido online.',
    canonicalPath: '/store',
    indexable: true,
  },
  '/chat': {
    title: 'Asistente Virtual y Soporte | CafeteriaHuertas',
    description:
      'Consulta disponibilidad del menú, precios en tiempo real, horarios de atención y el estado de tu pedido en CafeteriaHuertas.',
    canonicalPath: '/chat',
    indexable: true,
  },
  '/login': {
    title: 'Iniciar Sesión | CafeteriaHuertas',
    description: 'Acceso para clientes, baristas y administración de CafeteriaHuertas.',
    canonicalPath: '/login',
    indexable: false,
  },
  '/carritocliente': {
    title: 'Mi Carrito | CafeteriaHuertas',
    description: 'Revisa y confirma tu pedido de cafetería en línea en CafeteriaHuertas.',
    canonicalPath: '/carritocliente',
    indexable: false,
  },
  '/my-orders': {
    title: 'Mis Pedidos | CafeteriaHuertas',
    description: 'Seguimiento en tiempo real del estado de tus pedidos en CafeteriaHuertas.',
    canonicalPath: '/my-orders',
    indexable: false,
  },
}

function upsertMeta(attr: 'name' | 'property', key: string, content: string): void {
  let el = document.head.querySelector<HTMLMetaElement>(`meta[${attr}="${key}"]`)
  if (!el) {
    el = document.createElement('meta')
    el.setAttribute(attr, key)
    document.head.appendChild(el)
  }
  el.setAttribute('content', content)
}

function upsertCanonical(href: string): void {
  let link = document.head.querySelector<HTMLLinkElement>('link[rel="canonical"]')
  if (!link) {
    link = document.createElement('link')
    link.setAttribute('rel', 'canonical')
    document.head.appendChild(link)
  }
  link.setAttribute('href', href)
}

/**
 * Sincroniza dinámicamente `<title>`, meta descripción, etiquetas OpenGraph,
 * directiva `robots` y `<link rel="canonical">` según la ruta activa de React Router.
 */
export const RouteSeo: React.FC = () => {
  const { pathname } = useLocation()

  useEffect(() => {
    const config = ROUTE_SEO_MAP[pathname] ?? {
      ...DEFAULT_SEO,
      title: `Gestión Interna | CafeteriaHuertas`,
      canonicalPath: pathname === '/' ? '/' : pathname,
      indexable: false,
    }
    const canonicalUrl = `${SITE_ORIGIN}${config.canonicalPath === '/' ? '/' : config.canonicalPath}`

    document.title = config.title
    upsertMeta('name', 'description', config.description)
    upsertMeta('name', 'robots', config.indexable ? 'index, follow' : 'noindex, nofollow')
    upsertMeta('property', 'og:title', config.title)
    upsertMeta('property', 'og:description', config.description)
    upsertMeta('property', 'og:url', canonicalUrl)
    upsertCanonical(canonicalUrl)
  }, [pathname])

  return null
}

export default RouteSeo
