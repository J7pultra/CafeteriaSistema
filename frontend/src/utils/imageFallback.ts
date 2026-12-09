import type React from 'react'

/**
 * Imagen SVG embebida en formato Data URI utilizada como respaldo local
 * cuando la fotografía de un producto no existe o falla al cargarse desde red.
 * Evita peticiones HTTP adicionales y mantiene la estética oscura/dorada de la marca.
 */
export const DEFAULT_COFFEE_THUMB =
  "data:image/svg+xml;utf8," +
  encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="400" height="260" viewBox="0 0 400 260">
      <defs>
        <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stop-color="#1E1916"/>
          <stop offset="100%" stop-color="#110E0C"/>
        </linearGradient>
      </defs>
      <rect width="400" height="260" fill="url(#g)"/>
      <circle cx="200" cy="120" r="46" fill="none" stroke="#D4A373" stroke-width="2.5" stroke-opacity="0.55"/>
      <path d="M180 112h36v18a18 18 0 0 1-36 0v-18zm36 4h6a8 8 0 0 1 0 16h-6" fill="none" stroke="#D4A373" stroke-width="2.5" stroke-linecap="round"/>
      <text x="200" y="198" text-anchor="middle" font-family="sans-serif" font-size="13" fill="#C8BFB5" letter-spacing="1.5">SISTEMA CAFE</text>
    </svg>`
  )

/**
 * Manejador seguro de evento `onError` para etiquetas `<img>` de productos.
 *
 * Paso 1: Verifica `dataset.fallbackApplied` para impedir bucles infinitos de error.
 * Paso 2: Marca el nodo como procesado y reemplaza `src` con `DEFAULT_COFFEE_THUMB`.
 */
export const handleProductImageError = (e: React.SyntheticEvent<HTMLImageElement>) => {
  const img = e.currentTarget
  // Paso 1: Guardia anti-bucle en caso de error repetido sobre el mismo elemento img
  if (img.dataset.fallbackApplied === 'true') return
  // Paso 2: Marcar aplicación de respaldo y asignar el SVG en memoria
  img.dataset.fallbackApplied = 'true'
  img.src = DEFAULT_COFFEE_THUMB
}
