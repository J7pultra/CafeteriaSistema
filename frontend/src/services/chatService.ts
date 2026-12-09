import axios from 'axios'
import { generateCorrelationId } from './api'

/** URL base del orquestador MCP (vacía en Nginx/Docker; URL pública de Render en Vercel). */
const MCP_BASE_URL = (import.meta.env.VITE_MCP_BASE_URL || '').replace(/\/$/, '')

/** Comando de co-navegación y resaltado UI emitido por el agente IA hacia React. */
export interface UIAction {
  type: 'NAVIGATE' | 'TYPE_AND_SEARCH' | 'HIGHLIGHT_ELEMENT' | 'ADD_TO_CART_VISUAL' | 'OPEN_CART_DRAWER' | 'CLOSE_CART_DRAWER'
  route?: string
  targetId?: string
  text?: string
  animation?: string
  badgeText?: string
  scrollIntoView?: boolean
  durationMs?: number
  delayMs?: number
  product?: Record<string, unknown>
}

/** Resultado estructurado de ejecución de una herramienta MCP retornado al frontend. */
export interface ToolResult {
  tool: string
  success: boolean
  payload?: Record<string, any>
  error?: string
}

/** Modelo de mensaje renderizado en la interfaz del chat (usuario o asistente). */
export interface ChatMessage {
  id: string
  sender: 'user' | 'assistant'
  text: string
  timestamp: string
  toolUsed?: string
  toolData?: Record<string, unknown>
  tool_results?: ToolResult[]
  ui_actions?: UIAction[]
  riskLevel?: 'SAFE' | 'LOW' | 'SUSPICIOUS' | 'HIGH' | 'CRITICAL'
  blockedByShield?: boolean
  isStreaming?: boolean
  statusText?: string
}

/** Resumen mínimo de ítem del carrito enviado en cada turno para contexto del asistente. */
export interface CartItemPayload {
  id: number
  name: string
  quantity: number
  price: number
}

/** Contrato de respuesta completa del servicio `/api/chat` y metadatos SSE finales. */
export interface ChatResponse {
  reply: string
  tool_results?: ToolResult[]
  ui_actions?: UIAction[]
  toolUsed?: string
  toolData?: Record<string, unknown>
  riskLevel: 'SAFE' | 'LOW' | 'SUSPICIOUS' | 'HIGH' | 'CRITICAL'
  riskScore: number
  blockedByShield: boolean
  auditNotes: string[]
  traceId?: string
  cache_status?: string
  ttft_ms?: number
  total_ms?: number
  latency?: Record<string, unknown>
}

/** Manejadores reactivos invocados conforme llegan eventos tipados por Server-Sent Events. */
export interface StreamChatCallbacks {
  onStatus?: (status: { stage?: string; tools?: string[]; cache_status?: string }) => void
  onToken?: (delta: string, accumulatedText: string) => void
  onUiActions?: (actions: UIAction[]) => void
  onMetadata?: (meta: Partial<ChatResponse>) => void
}

/** Construye cabeceras JSON/SSE adjuntando JWT Bearer y `X-Correlation-Id`. */
function buildAuthHeaders(acceptHeader = 'application/json'): Record<string, string> {
  const token = localStorage.getItem('coffee_access_token')
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: acceptHeader,
    'X-Correlation-Id': generateCorrelationId(),
  }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }
  return headers
}

/** Abre conexión `fetch` streaming contra `/api/chat/stream` validando cuerpo legible y HTTP 2xx. */
async function openStreamResponse(
  url: string,
  payload: Record<string, unknown>,
  headers: Record<string, string>,
  signal?: AbortSignal
): Promise<Response> {
  const response = await fetch(url, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal,
  })
  if (!response.ok || !response.body) {
    throw new Error(`Stream HTTP ${response.status}`)
  }
  return response
}

/**
 * Servicio cliente del asistente conversacional (REST síncrono + streaming SSE con watchdogs y fallback).
 */
export const chatService = {
  /** Envía un mensaje completo por `/api/chat` con fallback a localhost:8000 y mensaje de resiliencia. */
  async sendMessage(
    message: string,
    currentCart: CartItemPayload[] = [],
    voiceMode = false
  ): Promise<ChatResponse> {
    const headers = buildAuthHeaders('application/json')
    const payload = {
      message,
      current_cart: currentCart,
      ...(voiceMode ? { voice_mode: true } : {}),
    }

    try {
      const response = await axios.post<ChatResponse>(`${MCP_BASE_URL}/api/chat`, payload, {
        headers,
        timeout: 45000,
      })
      return response.data
    } catch {
      try {
        const direct = await axios.post<ChatResponse>('http://localhost:8000/api/chat', payload, {
          headers,
          timeout: 45000,
        })
        return direct.data
      } catch {
        return {
          reply:
            'Disculpa, no pude establecer conexión con el asistente de café. Por favor verifica que el servicio esté en ejecución.',
          ui_actions: [],
          riskLevel: 'SAFE',
          riskScore: 0,
          blockedByShield: false,
          auditNotes: ['Error de conexión con el servicio de asistencia'],
        }
      }
    }
  },

  /**
   * Consume `/api/chat/stream` vía SSE emitiendo tokens progresivos, acciones UI y metadatos de telemetría.
   * Incorpora temporizadores de inactividad (45s) y total (75s) tolerantes a cold starts, además de fallback a `/api/chat` si falla la conexión.
   */
  async streamMessage(
    message: string,
    currentCart: CartItemPayload[] = [],
    callbacks: StreamChatCallbacks = {},
    signal?: AbortSignal,
    voiceMode = false,
    timeouts: { inactivityMs?: number; totalMs?: number } = {}
  ): Promise<ChatResponse> {
    const headers = buildAuthHeaders('text/event-stream')
    const payload = {
      message,
      current_cart: currentCart,
      ...(voiceMode ? { voice_mode: true } : {}),
    }

    const inactivityMs = timeouts.inactivityMs ?? 45000
    const totalMs = timeouts.totalMs ?? 75000
    const internalController = new AbortController()
    let timedOut = false
    let inactivityTimer: ReturnType<typeof setTimeout> | null = null
    let totalTimer: ReturnType<typeof setTimeout> | null = null

    const clearWatchdogs = () => {
      if (inactivityTimer !== null) {
        clearTimeout(inactivityTimer)
        inactivityTimer = null
      }
      if (totalTimer !== null) {
        clearTimeout(totalTimer)
        totalTimer = null
      }
    }

    const resetInactivityTimer = () => {
      if (inactivityTimer !== null) {
        clearTimeout(inactivityTimer)
      }
      inactivityTimer = setTimeout(() => {
        timedOut = true
        internalController.abort()
      }, inactivityMs)
    }

    if (signal?.aborted) {
      throw new DOMException('Aborted', 'AbortError')
    }
    const onExternalAbort = () => {
      internalController.abort()
    }
    signal?.addEventListener('abort', onExternalAbort, { once: true })

    totalTimer = setTimeout(() => {
      timedOut = true
      internalController.abort()
    }, totalMs)
    resetInactivityTimer()

    let response: Response | null = null
    try {
      response = await openStreamResponse(`${MCP_BASE_URL}/api/chat/stream`, payload, headers, internalController.signal)
    } catch {
      if (signal?.aborted) {
        clearWatchdogs()
        signal.removeEventListener('abort', onExternalAbort)
        throw new DOMException('Aborted', 'AbortError')
      }
      if (timedOut) {
        clearWatchdogs()
        signal?.removeEventListener('abort', onExternalAbort)
        throw new Error('Tiempo de espera agotado conectando con el asistente.')
      }
      try {
        resetInactivityTimer()
        response = await openStreamResponse(
          'http://localhost:8000/api/chat/stream',
          payload,
          headers,
          internalController.signal
        )
      } catch (secondErr) {
        clearWatchdogs()
        signal?.removeEventListener('abort', onExternalAbort)
        if (signal?.aborted || (secondErr instanceof Error && secondErr.name === 'AbortError' && !timedOut)) {
          throw new DOMException('Aborted', 'AbortError')
        }
        if (timedOut) {
          throw new Error('Tiempo de espera agotado conectando con el asistente.')
        }
        // Transparent fallback to non-streaming /api/chat if SSE stream cannot be established
        const fallback = await chatService.sendMessage(message, currentCart, voiceMode)
        if (fallback.ui_actions && fallback.ui_actions.length > 0) {
          callbacks.onUiActions?.(fallback.ui_actions)
        }
        if (fallback.reply) {
          callbacks.onToken?.(fallback.reply, fallback.reply)
        }
        callbacks.onMetadata?.(fallback)
        return fallback
      }
    }

    const reader = response.body!.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''
    let accumulatedReply = ''
    let receivedDoneEvent = false
    let finalMeta: Partial<ChatResponse> = {
      ui_actions: [],
      tool_results: [],
      riskLevel: 'SAFE',
      riskScore: 0,
      blockedByShield: false,
      auditNotes: [],
    }
    let uiActionsDelivered = false

    const processEventBlock = (block: string) => {
      const trimmed = block.trim()
      if (!trimmed) return

      let eventType = 'message'
      const dataLines: string[] = []
      for (const line of trimmed.split(/\r?\n/)) {
        if (line.startsWith('event:')) {
          eventType = line.slice(6).trim()
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trim())
        }
      }
      if (dataLines.length === 0) return

      let parsed: Record<string, any>
      try {
        parsed = JSON.parse(dataLines.join('\n'))
      } catch {
        return
      }

      if (eventType === 'status') {
        callbacks.onStatus?.(parsed)
      } else if (eventType === 'ui_actions') {
        const actions = (parsed.ui_actions || []) as UIAction[]
        finalMeta.ui_actions = actions
        if (actions.length > 0 && !uiActionsDelivered) {
          uiActionsDelivered = true
          callbacks.onUiActions?.(actions)
        }
      } else if (eventType === 'token') {
        const delta = String(parsed.delta ?? '')
        if (delta) {
          accumulatedReply += delta
          callbacks.onToken?.(delta, accumulatedReply)
        }
      } else if (eventType === 'metadata') {
        finalMeta = { ...finalMeta, ...parsed }
        const actions = (parsed.ui_actions || []) as UIAction[]
        if (actions.length > 0 && !uiActionsDelivered) {
          uiActionsDelivered = true
          callbacks.onUiActions?.(actions)
        }
        callbacks.onMetadata?.(finalMeta)
      } else if (eventType === 'done') {
        receivedDoneEvent = true
      }
    }

    try {
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        resetInactivityTimer()
        buffer += decoder.decode(value, { stream: true })
        const parts = buffer.split(/\r?\n\r?\n/)
        buffer = parts.pop() || ''
        for (const part of parts) {
          processEventBlock(part)
        }
      }
      buffer += decoder.decode()
      if (buffer.trim()) {
        processEventBlock(buffer)
      }
    } catch (streamErr) {
      if (signal?.aborted) {
        throw new DOMException('Aborted', 'AbortError')
      }
      if (timedOut) {
        throw new Error('Tiempo de espera agotado recibiendo la respuesta del asistente.')
      }
      if (streamErr instanceof Error && streamErr.name === 'AbortError') {
        throw streamErr
      }
      // If stream broke before receiving any text, recover transparently via /api/chat
      if (!accumulatedReply) {
        const fallback = await chatService.sendMessage(message, currentCart, voiceMode)
        if (fallback.ui_actions && fallback.ui_actions.length > 0) {
          callbacks.onUiActions?.(fallback.ui_actions)
        }
        if (fallback.reply) {
          callbacks.onToken?.(fallback.reply, fallback.reply)
        }
        callbacks.onMetadata?.(fallback)
        return fallback
      }
    } finally {
      clearWatchdogs()
      signal?.removeEventListener('abort', onExternalAbort)
      try {
        reader.releaseLock()
      } catch {
        // Ignore already-released reader locks
      }
    }

    if (!accumulatedReply && !finalMeta.reply && !receivedDoneEvent) {
      const recoveryMsg = 'No pude completar la consulta en este momento. ¿Puedes repetirlo?'
      callbacks.onToken?.(recoveryMsg, recoveryMsg)
      return {
        reply: recoveryMsg,
        tool_results: finalMeta.tool_results || [],
        ui_actions: finalMeta.ui_actions || [],
        toolUsed: finalMeta.toolUsed,
        toolData: finalMeta.toolData,
        riskLevel: finalMeta.riskLevel || 'SAFE',
        riskScore: finalMeta.riskScore ?? 0,
        blockedByShield: Boolean(finalMeta.blockedByShield),
        auditNotes: finalMeta.auditNotes || [],
        traceId: finalMeta.traceId,
        cache_status: finalMeta.cache_status,
        ttft_ms: finalMeta.ttft_ms,
        total_ms: finalMeta.total_ms,
        latency: finalMeta.latency,
      }
    }

    return {
      reply: accumulatedReply || finalMeta.reply || '',
      tool_results: finalMeta.tool_results || [],
      ui_actions: finalMeta.ui_actions || [],
      toolUsed: finalMeta.toolUsed,
      toolData: finalMeta.toolData,
      riskLevel: finalMeta.riskLevel || 'SAFE',
      riskScore: finalMeta.riskScore ?? 0,
      blockedByShield: Boolean(finalMeta.blockedByShield),
      auditNotes: finalMeta.auditNotes || [],
      traceId: finalMeta.traceId,
      cache_status: finalMeta.cache_status,
      ttft_ms: finalMeta.ttft_ms,
      total_ms: finalMeta.total_ms,
      latency: finalMeta.latency,
    }
  },

  /**
   * Limpia en el servidor (`POST /api/chat/reset`) el historial de memoria en Redis DB 0 y acciones pendientes (DB 1)
   * al reiniciar una conversación desde la interfaz web.
   */
  async resetSession(): Promise<void> {
    const headers = buildAuthHeaders('application/json')
    try {
      await axios.post(`${MCP_BASE_URL}/api/chat/reset`, {}, { headers, timeout: 4000 })
    } catch {
      try {
        await axios.post('http://localhost:8000/api/chat/reset', {}, { headers, timeout: 4000 })
      } catch {
        // Falla silenciosa si el endpoint de reset no está accesible en pruebas locales
      }
    }
  },
}

export default chatService
