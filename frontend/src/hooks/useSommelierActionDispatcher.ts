import { useNavigate } from 'react-router-dom'
import { useCallback, useState } from 'react'
import type { UIAction } from '../services/chatService'

/**
 * Pausa asíncrona ligera utilizada para secuenciar pasos de co-navegación y escritura simulada.
 */
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/**
 * Busca un elemento en el DOM por `[data-sommelier-id="<targetId>"]` o `#<targetId>`,
 * reintentando en intervalos de 40ms hasta `maxWaitMs` para tolerar montajes diferidos tras navegación.
 *
 * @param targetId Identificador lógico del componente destino en la interfaz.
 * @param maxWaitMs Tiempo máximo de espera antes de abortar la búsqueda (1000ms por defecto).
 * @returns El `HTMLElement` localizado o `null` si no apareció dentro de la ventana de espera.
 */
async function waitForElement(targetId: string, maxWaitMs = 1000): Promise<HTMLElement | null> {
  // Paso 1: Sondear el DOM cada 40ms priorizando atributos semánticos data-sommelier-id sobre id nativo
  const startTime = Date.now()
  while (Date.now() - startTime < maxWaitMs) {
    const el =
      (document.querySelector(`[data-sommelier-id="${targetId}"]`) as HTMLElement) ||
      (document.getElementById(targetId) as HTMLElement)
    if (el) return el
    await sleep(40)
  }
  return null
}

/**
 * Hook orquestador de co-navegación visual ejecutada por el Sommelier AI.
 *
 * Traduce el arreglo declarativo `UIAction[]` proveniente del backend MCP (SSE `ui_actions`
 * o `metadata`) en secuencias ordenadas sobre el cliente React:
 * - `NAVIGATE`: Cierra drawers abiertos y navega sin recargar si la ruta difiere de la actual.
 * - `TYPE_AND_SEARCH`: Desplaza el cursor virtual, localiza el input controlado de React y
 *   simula tecleo carácter a carácter usando el setter nativo de `HTMLInputElement`.
 * - `HIGHLIGHT_ELEMENT`: Mueve el cursor, hace scroll suave y emite `sommelier:highlight`.
 * - `ADD_TO_CART_VISUAL`, `OPEN_CART_DRAWER` y `CLOSE_CART_DRAWER`: Sincronizan `CartContext`.
 *
 * @returns `{ dispatchActions, isExecuting, statusMessage }` para controlar feedback en UI.
 */
export function useSommelierActionDispatcher() {
  const navigate = useNavigate()
  const [isExecuting, setIsExecuting] = useState(false)
  const [statusMessage, setStatusMessage] = useState<string | null>(null)

  const dispatchActions = useCallback(
    async (actions?: UIAction[]) => {
      // Paso 1: Cortocircuitar si no existen acciones UI pendientes
      if (!actions || actions.length === 0) return

      setIsExecuting(true)

      // Paso 2: Ejecutar secuencialmente cada acción respetando orden causal (ej. navegar antes de resaltar)
      for (const action of actions) {
        // Limitar retardos artificiales a un máximo de 50ms para mantener respuesta instantánea
        const delay = Math.min(action.delayMs ?? 0, 50)
        if (delay > 0) {
          await sleep(delay)
        }

        switch (action.type) {
          case 'NAVIGATE': {
            // Paso 2.1: Cerrar automáticamente drawers superpuestos (p. ej. carrito) antes de cambiar de vista
            window.dispatchEvent(new CustomEvent('sommelier:close-cart'))

            if (action.route) {
              const currentPath = window.location.pathname.replace(/\/$/, '') || '/'
              const targetRoute = action.route.replace(/\/$/, '') || '/'

              // Paso 2.2: Evitar navegación redundante si ya estamos en la ruta destino (incluye alias '/' <-> '/store')
              const isSameRoute =
                currentPath === targetRoute ||
                ((currentPath === '/' || currentPath === '/store') &&
                  (targetRoute === '/' || targetRoute === '/store'))

              if (!isSameRoute) {
                setStatusMessage(`Navegando a ${action.route}...`)
                navigate(action.route)
                // Paso 2.3: Breve pausa de 50ms para permitir el montaje del nuevo árbol de ruta
                await sleep(50)
              }
            }
            break
          }

          case 'TYPE_AND_SEARCH': {
            const targetId = action.targetId || 'catalog-search-input'
            setStatusMessage('Sommelier AI está buscando...')

            // Paso 2.4: Posicionar cursor virtual y notificar inicio de escritura asistida
            window.dispatchEvent(
              new CustomEvent('sommelier:cursor-move', {
                detail: { targetId, label: 'Sommelier AI ✨' },
              })
            )

            window.dispatchEvent(
              new CustomEvent('sommelier:typing-status', {
                detail: { isTyping: true, text: action.text },
              })
            )

            // Paso 2.5: Esperar a que el input esté montado y usar el setter nativo del prototipo para compatibilidad con React
            const inputEl = (await waitForElement(targetId)) as HTMLInputElement | null
            if (inputEl) {
              inputEl.scrollIntoView({ behavior: 'smooth', block: 'center' })
              inputEl.focus()

              const textToType = action.text || ''
              const nativeInputValueSetter = Object.getOwnPropertyDescriptor(
                window.HTMLInputElement.prototype,
                'value'
              )?.set

              // Paso 2.6: Inyectar caracteres progresivamente cada 15ms emitiendo solo 'input' para evitar doble render
              for (let i = 0; i <= textToType.length; i++) {
                const partial = textToType.slice(0, i)
                nativeInputValueSetter?.call(inputEl, partial)
                inputEl.dispatchEvent(new Event('input', { bubbles: true }))
                await sleep(15)
              }

              // Paso 2.7: Emitir evento 'change' final una única vez al completar la cadena
              inputEl.dispatchEvent(new Event('change', { bubbles: true }))
            }

            window.dispatchEvent(
              new CustomEvent('sommelier:typing-status', {
                detail: { isTyping: false, text: action.text },
              })
            )
            break
          }

          case 'HIGHLIGHT_ELEMENT': {
            if (action.targetId) {
              // Paso 2.8: Si la acción transporta un producto creado/actualizado/desactivado,
              // sincroniza el catálogo en tiempo real antes de localizar y enfocar la fila DOM
              if (action.product) {
                await waitForElement('catalog-search-input', 1200)
                window.dispatchEvent(
                  new CustomEvent('sommelier:catalog-updated', {
                    detail: {
                      product: action.product,
                      targetId: action.targetId,
                      badgeText: action.badgeText,
                      durationMs: action.durationMs,
                    },
                  })
                )
                await sleep(45)
              }

              // Paso 2.9: Esperar montaje del nodo, desplazar vista suavemente y mover el cursor virtual
              const targetEl = await waitForElement(action.targetId, 1600)
              if (targetEl && action.scrollIntoView !== false && typeof targetEl.scrollIntoView === 'function') {
                targetEl.scrollIntoView({ behavior: 'smooth', block: 'center' })
              }

              window.dispatchEvent(
                new CustomEvent('sommelier:cursor-move', {
                  detail: { targetId: action.targetId, label: 'Sommelier AI ✨' },
                })
              )

              // Paso 2.10: Emitir evento de resaltado para el overlay de 60 FPS (SommelierHighlighter)
              window.dispatchEvent(
                new CustomEvent('sommelier:highlight', {
                  detail: {
                    targetId: action.targetId,
                    animation: action.animation || 'pulse-glow',
                    badgeText: action.badgeText || '¡Selección Sommelier AI!',
                    durationMs: action.durationMs || 4000,
                  },
                })
              )
            }
            break
          }

          case 'ADD_TO_CART_VISUAL': {
            // Paso 2.10: Sincronizar agregado al carrito desde el asistente hacia CartContext
            window.dispatchEvent(
              new CustomEvent('sommelier:add-to-cart', {
                detail: {
                  product: action.product,
                },
              })
            )
            break
          }

          case 'OPEN_CART_DRAWER': {
            // Paso 2.11: Abrir el drawer lateral del carrito
            window.dispatchEvent(new CustomEvent('sommelier:open-cart'))
            break
          }

          case 'CLOSE_CART_DRAWER': {
            // Paso 2.12: Cerrar el drawer lateral del carrito
            window.dispatchEvent(new CustomEvent('sommelier:close-cart'))
            break
          }
        }
      }

      // Paso 3: Liberar estado de ejecución al concluir toda la cola de acciones
      setIsExecuting(false)
      setStatusMessage(null)
    },
    [navigate]
  )

  return {
    dispatchActions,
    isExecuting,
    statusMessage,
  }
}

export default useSommelierActionDispatcher
