import React, { useState, useRef, useEffect } from 'react'
import { useLocation } from 'react-router-dom'
import {
  X,
  MessageSquare,
  RotateCcw,
  Headphones,
  Mic,
  AudioLines,
} from 'lucide-react'
import { useAuth } from '../../context/AuthContext'
import { useCart } from '../../context/CartContext'
import chatService, { type ChatMessage, type UIAction } from '../../services/chatService'
import useSommelierActionDispatcher from '../../hooks/useSommelierActionDispatcher'
import useVoiceAssistant from '../../hooks/useVoiceAssistant'
import VoiceChatInputBar from './VoiceChatInputBar'

/**
 * Formatea la hora actual en HH:MM para sellar cada burbuja de mensaje del widget.
 */
const getNowTime = () => new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })

/**
 * Widget flotante global de asistencia conversacional y multimodal (texto + voz).
 * Se adapta dinámicamente al rol autenticado (`ROLE_ADMIN`, `ROLE_BARISTA`, `ROLE_CUSTOMER`),
 * orquesta streaming SSE en tiempo real, reproducción TTS por oraciones, Barge-In,
 * pausa/Push-to-Talk de micrófono y ejecución de acciones visuales en la UI (`ui_actions`).
 * Se oculta automáticamente en `/chat` y cuando el drawer del carrito está abierto.
 */
export const FloatingChatWidget: React.FC = () => {
  const location = useLocation()
  const { user } = useAuth()
  const { cart, addToCart, isCartOpen } = useCart()
  // Visibilidad de la ventana emergente del chat flotante
  const [isOpen, setIsOpen] = useState(false)
  // Despachador de acciones UI emitidas por el Sommelier/Agente (navegación, resaltado, búsqueda)
  const { dispatchActions, isExecuting, statusMessage } = useSommelierActionDispatcher()

  // Derivación del perfil activo y configuración de textos/sugerencias rápidas según rol
  const userRole = user?.roles?.[0] || 'ROLE_CUSTOMER'
  const isAdmin = userRole === 'ROLE_ADMIN'
  const isBarista = userRole === 'ROLE_BARISTA'

  const roleConfig = isAdmin
    ? {
        title: 'Asistente de Operaciones',
        badge: 'Administración',
        buttonLabel: 'Asistente',
        welcome:
          '¡Hola! ¿Cómo va todo? Soy tu apoyo en operaciones de Sistema Café. Si quieres revisar el inventario, ver cómo van las ventas o chequear algún pedido, dime y lo vemos juntos.',
        chips: [
          'Reporte de stock bajo',
          'Resumen de ventas',
          'Clientes registrados',
          'Productos en catálogo',
        ],
      }
    : isBarista
    ? {
        title: 'Asistente de Barra',
        badge: 'Estación de Barra',
        buttonLabel: 'Asistente',
        welcome:
          '¡Hola! ¿Qué tal la barra hoy? Dime si quieres ver qué pedidos están en marcha o revisar el stock de algún producto.',
        chips: [
          'Pedidos en preparación',
          'Productos disponibles',
          'Consultar stock de leche',
          'Ver pedidos pendientes',
        ],
      }
    : {
        title: 'Soporte y Consultas',
        badge: 'Atención al Cliente',
        buttonLabel: 'Soporte',
        welcome:
          '¡Hola! Qué gusto saludarte por aquí. ¿Qué te provoca hoy? Te puedo contar sobre nuestras bebidas, postres o ayudarte con tu pedido.',
        chips: [
          'Ver bebidas calientes',
          'Opciones de repostería',
          'Consultar horarios',
          'Información de membresía',
        ],
      }

  // Historial local de mensajes inicializado con la bienvenida contextual al rol
  const [messages, setMessages] = useState<ChatMessage[]>(() => [
    {
      id: 'float-welcome',
      sender: 'assistant',
      text: roleConfig.welcome,
      timestamp: getNowTime(),
      riskLevel: 'SAFE',
    },
  ])
  // Texto escrito manualmente en la barra inferior
  const [input, setInput] = useState('')
  // Indica si el usuario redacta manualmente para priorizar `input` sobre `liveTranscript`
  const [manualTyping, setManualTyping] = useState(false)
  // Bandera de espera mientras no llega el primer token SSE o la respuesta REST
  const [loading, setLoading] = useState(false)
  // Marcador DOM al final del listado para auto-scroll suave
  const messagesEndRef = useRef<HTMLDivElement>(null)
  // Guarda el rol previo para regenerar el mensaje de bienvenida ante cambios de sesión/rol
  const prevRoleRef = useRef<string>(userRole)
  // AbortController del stream SSE vigente; permite cancelación inmediata al hacer Barge-In o reset
  const sseAbortRef = useRef<AbortController | null>(null)
  // Identificador incremental anti-cuelgues: evita que respuestas tardías o abortadas apaguen el `loading` de un turno más reciente
  const activeRequestIdRef = useRef<number>(0)
  // Puente mutable hacia `handleSend` para que los callbacks de voz siempre usen el estado actualizado de carrito y rol
  const handleSendRef = useRef<(manualText?: string) => void | Promise<void>>(() => {})

  // Hook maestro de voz: gestiona STT (Web Speech API con fallback automático a Whisper + VAD),
  // reproducción TTS en cola por oración, pausa de micrófono y Push-to-Talk.
  const {
    voiceModeEnabled,
    voiceState,
    liveTranscript,
    micLevel,
    isRecordingVad,
    isTranscribing,
    isMicPaused,
    isPushToTalkActive,
    voiceNotice,
    toggleVoiceMode,
    turnOffVoiceMode,
    toggleMicPause,
    startPushToTalk,
    endPushToTalk,
    feedStreamDelta,
    flushStreamSpeech,
    interruptSpeech,
    markThinkingStart,
    markTurnFinished,
    notifyUserTyping,
    clearLiveTranscript,
  } = useVoiceAssistant({
    // Autoenvío al detectar pausa de silencio post-habla o al soltar Push-to-Talk
    onAutoSendMessage: (transcript) => handleSendRef.current(transcript),
    // Barge-In sobre SSE en vuelo: invalida el turno actual, aborta la conexión HTTP y libera el spinner
    onInterruptStream: () => {
      activeRequestIdRef.current += 1
      sseAbortRef.current?.abort()
      sseAbortRef.current = null
      setLoading(false)
    },
    isRequestLoading: loading,
  })

  // Sincroniza el saludo inicial cuando cambia el usuario/rol autenticado
  useEffect(() => {
    if (prevRoleRef.current !== userRole) {
      prevRoleRef.current = userRole
      setMessages([
        {
          id: 'float-welcome',
          sender: 'assistant',
          text: roleConfig.welcome,
          timestamp: getNowTime(),
          riskLevel: 'SAFE',
        },
      ])
    }
  }, [userRole, roleConfig.welcome])

  // Desplaza la vista de conversación hasta el último mensaje o indicador de carga
  const scrollToBottom = () => {
    if (typeof messagesEndRef.current?.scrollIntoView === 'function') {
      messagesEndRef.current.scrollIntoView({ behavior: 'smooth' })
    }
  }

  // Mantiene el scroll al fondo al recibir tokens, cambiar estado de carga o abrir el widget
  useEffect(() => {
    if (isOpen) {
      scrollToBottom()
    }
  }, [messages, loading, isOpen])

  /**
   * Ciclo completo de envío conversacional (SSE + Voz + Anti-cuelgues):
   * 1. Valida entrada y bloquea envíos duplicados en modo texto (en modo voz permite Barge-In).
   * 2. Ejecuta Barge-In preventivo (`interruptSpeech({ abortStream: true })`) para cortar TTS/SSE previos.
   * 3. Registra `reqId` en `activeRequestIdRef`, crea `AbortController` en `sseAbortRef` y abre turno de voz.
   * 4. Consume SSE (`chatService.streamMessage` con watchdogs de 15s inactividad / 25s total y fallback a REST):
   *    - En `onToken`: desactiva `loading`, alimenta `feedStreamDelta` para TTS progresivo y agrupa repintados con `requestAnimationFrame`.
   *    - En `onUiActions`: dispara acciones UI una sola vez.
   *    - Al finalizar: vacía remanente hablado (`flushStreamSpeech`), cierra turno de voz (`markTurnFinished`) y aplica `add_to_cart`.
   * 5. Si ocurre `AbortError`, limpia burbujas vacías conservando texto parcial; en `finally` libera refs solo si coinciden con el turno vigente.
   */
  const handleSend = async (manualText?: string) => {
    const textToSend = (manualText ?? input).trim()
    // En modo texto evita reenvíos mientras carga; en modo voz permite interrumpir la petición previa
    if (!textToSend || (loading && !voiceModeEnabled)) return

    // Barge-In preventivo: detiene audio en reproducción y aborta cualquier stream SSE pendiente
    interruptSpeech({ abortStream: true })

    // Registro del turno activo para proteger el estado contra respuestas tardías (race conditions)
    const reqId = ++activeRequestIdRef.current
    const streamController = new AbortController()
    sseAbortRef.current = streamController
    // Cambia el estado de voz a 'thinking' y devuelve el ID de turno para filtrar deltas TTS obsoletos
    const voiceTurnId = markThinkingStart()

    const userMsg: ChatMessage = {
      id: `u-${Date.now()}`,
      sender: 'user',
      text: textToSend,
      timestamp: getNowTime(),
    }

    setMessages((prev) => [...prev, userMsg])
    if (!manualText) setInput('')
    setManualTyping(false)
    clearLiveTranscript()
    setLoading(true)

    try {
      // Snapshot del carrito actual enviado como contexto para consultas o adiciones asistidas
      const cartPayload = cart.map((item) => ({
        id: item.product.id,
        name: item.product.name,
        quantity: item.quantity,
        price: Number(item.product.unitPrice ?? item.product.price ?? 0),
      }))

      if (typeof chatService.streamMessage === 'function') {
        const streamMsgId = `a-${Date.now()}`
        let inserted = false
        let actionsDispatched = false
        let rafPending = false
        let latestText = ''

        // Vuelca el texto acumulado en el historial agrupando múltiples tokens por frame de render
        const flushText = () => {
          rafPending = false
          const textSnapshot = latestText
          setMessages((prev) => {
            if (!inserted) {
              inserted = true
              return [
                ...prev,
                {
                  id: streamMsgId,
                  sender: 'assistant',
                  text: textSnapshot,
                  timestamp: getNowTime(),
                  isStreaming: true,
                },
              ]
            }
            return prev.map((m) => (m.id === streamMsgId ? { ...m, text: textSnapshot } : m))
          })
        }

        const response = await chatService.streamMessage(
          textToSend,
          cartPayload,
          {
            onToken: (delta, accumulated) => {
              latestText = accumulated
              // Oculta "Consultando sistema..." al recibir el primer fragmento del stream vigente
              if (activeRequestIdRef.current === reqId) {
                setLoading(false)
              }
              // Envía cada delta al segmentador de oraciones TTS mientras se sigue recibiendo texto
              feedStreamDelta(delta, voiceTurnId)
              if (!inserted || typeof window.requestAnimationFrame !== 'function') {
                flushText()
              } else if (!rafPending) {
                rafPending = true
                window.requestAnimationFrame(flushText)
              }
            },
            onUiActions: async (actions: UIAction[]) => {
              if (!actionsDispatched && actions.length > 0) {
                actionsDispatched = true
                await dispatchActions(actions)
              }
            },
          },
          streamController.signal,
          voiceModeEnabled
        )

        // Cierre del ciclo de voz del turno: reproduce la última oración incompleta y habilita retorno a escucha
        flushStreamSpeech(voiceTurnId)
        markTurnFinished(voiceTurnId)

        // Consolida la burbuja final con metadatos de herramientas, riesgo y bloqueo
        setMessages((prev) => {
          const finalMsg: ChatMessage = {
            id: streamMsgId,
            sender: 'assistant',
            text: response.reply || latestText,
            timestamp: getNowTime(),
            toolUsed: response.toolUsed,
            toolData: response.toolData,
            ui_actions: response.ui_actions,
            riskLevel: response.riskLevel,
            blockedByShield: response.blockedByShield,
            isStreaming: false,
          }
          if (!inserted) {
            return [...prev, finalMsg]
          }
          return prev.map((m) => (m.id === streamMsgId ? finalMsg : m))
        })

        // Sincroniza cambios al carrito ejecutados por herramientas del backend (p. ej. add_to_cart)
        if (response.tool_results && response.tool_results.length > 0) {
          for (const tr of response.tool_results) {
            if (tr.tool === 'add_to_cart' && tr.success && tr.payload) {
              const qty = Number(tr.payload.quantity) || 1
              addToCart(tr.payload as any, qty)
            }
          }
        }
        if (!actionsDispatched && response.ui_actions && response.ui_actions.length > 0) {
          await dispatchActions(response.ui_actions)
        }
      } else {
        // Ruta alternativa sin streaming: petición REST completa con síntesis posterior de voz
        const response = await chatService.sendMessage(textToSend, cartPayload, voiceModeEnabled)
        feedStreamDelta(response.reply, voiceTurnId)
        flushStreamSpeech(voiceTurnId)
        markTurnFinished(voiceTurnId)

        const assistantMsg: ChatMessage = {
          id: `a-${Date.now()}`,
          sender: 'assistant',
          text: response.reply,
          timestamp: getNowTime(),
          toolUsed: response.toolUsed,
          toolData: response.toolData,
        }
        setMessages((prev) => [...prev, assistantMsg])
        if (response.tool_results && response.tool_results.length > 0) {
          for (const tr of response.tool_results) {
            if (tr.tool === 'add_to_cart' && tr.success && tr.payload) {
              const qty = Number(tr.payload.quantity) || 1
              addToCart(tr.payload as any, qty)
            }
          }
        }
        if (response.ui_actions && response.ui_actions.length > 0) {
          await dispatchActions(response.ui_actions)
        }
      }
    } catch (err) {
      // Cancelación controlada por Barge-In, reinicio o nuevo envío: limpia burbuja streaming sin mostrar error
      if (err instanceof Error && err.name === 'AbortError') {
        markTurnFinished(voiceTurnId)
        setMessages((prev) =>
          prev
            .filter((m) => !(m.isStreaming && !m.text.trim()))
            .map((m) => (m.isStreaming ? { ...m, isStreaming: false } : m))
        )
        return
      }
      // Error de red o timeout del watchdog SSE: restablece estado de voz y notifica al usuario
      markTurnFinished(voiceTurnId)
      setMessages((prev) => [
        ...prev,
        {
          id: `err-${Date.now()}`,
          sender: 'assistant',
          text:
            err instanceof Error && err.message.trim()
              ? err.message
              : 'No se pudo contactar el servicio de asistencia. Intenta nuevamente.',
          timestamp: getNowTime(),
        },
      ])
    } finally {
      // Anti-cuelgues: solo el controlador y el reqId vigentes limpian las banderas globales
      if (sseAbortRef.current === streamController) {
        sseAbortRef.current = null
      }
      if (activeRequestIdRef.current === reqId) {
        setLoading(false)
      }
    }
  }

  // Actualiza el puntero tras cada render para que los callbacks persistentes de voz lean el closure actual
  useEffect(() => {
    handleSendRef.current = handleSend
  })

  // Aborta audio/SSE en curso y restaura la conversación al mensaje de bienvenida del rol
  const handleReset = () => {
    interruptSpeech({ abortStream: true })
    setInput('')
    setManualTyping(false)
    clearLiveTranscript()
    void chatService.resetSession?.()
    setMessages([
      {
        id: 'float-welcome-reset',
        sender: 'assistant',
        text: roleConfig.welcome,
        timestamp: getNowTime(),
        riskLevel: 'SAFE',
      },
    ])
  }

  // Anti-cuelgues al cerrar el widget: apaga completamente micrófono, AudioContext y TTS antes de ocultar la ventana
  const handleCloseWidget = () => {
    turnOffVoiceMode()
    setIsOpen(false)
  }

  // Oculta el widget flotante cuando ya se está en la vista dedicada /chat o el carrito lateral está abierto
  if (location.pathname === '/chat' || isCartOpen) {
    return null
  }

  return (
    <div
      style={{
        position: 'fixed',
        bottom: '24px',
        right: '24px',
        zIndex: 95,
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'flex-end',
      }}
    >
      {/* Botón disparador flotante cuando el panel conversacional está contraído */}
      {!isOpen && (
        <button
          onClick={() => setIsOpen(true)}
          className="chat-trigger-pulse"
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: '8px',
            padding: '10px 18px',
            borderRadius: '24px',
            backgroundColor: 'var(--accent-gold)',
            color: '#140e0a',
            border: 'none',
            boxShadow: '0 4px 16px rgba(0,0,0,0.4)',
            cursor: 'pointer',
            fontWeight: 600,
            fontSize: '0.88rem',
            transition: 'transform 0.25s cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.25s ease',
          }}
          onMouseEnter={(e) => (e.currentTarget.style.transform = 'translateY(-3px) scale(1.04)')}
          onMouseLeave={(e) => (e.currentTarget.style.transform = 'translateY(0) scale(1)')}
          data-testid="floating-chat-trigger"
        >
          <MessageSquare size={17} />
          <span>{roleConfig.buttonLabel}</span>
        </button>
      )}

      {/* Ventana desplegada del asistente flotante */}
      {isOpen && (
        <div
          className="chat-window-pop"
          style={{
            width: 'min(380px, calc(100vw - 2rem))',
            height: '520px',
            maxHeight: 'calc(100vh - 2rem)',
            backgroundColor: '#140e0a',
            borderRadius: '12px',
            border: '1px solid rgba(212, 163, 115, 0.35)',
            boxShadow: '0 16px 48px rgba(0,0,0,0.9)',
            display: 'flex',
            flexDirection: 'column',
            overflow: 'hidden',
          }}
        >
          {/* Cabecera del widget: título por rol, toggle de modo voz humana, reinicio y cierre */}
          <div
            style={{
              padding: '12px 16px',
              backgroundColor: '#1d1510',
              borderBottom: '1px solid rgba(212, 163, 115, 0.2)',
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
              flexShrink: 0,
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              <MessageSquare size={16} color="var(--accent-gold)" />
              <div>
                <div style={{ color: 'var(--accent-gold)', fontSize: '0.88rem', fontWeight: 600 }}>
                  {roleConfig.title}
                </div>
                <div style={{ fontSize: '0.7rem', color: 'var(--text-muted)' }}>
                  {roleConfig.badge}
                </div>
              </div>
            </div>

            <div style={{ display: 'flex', alignItems: 'center', gap: '6px' }}>
              <button
                type="button"
                onClick={() => {
                  setManualTyping(false)
                  clearLiveTranscript()
                  void toggleVoiceMode()
                }}
                title={voiceModeEnabled ? 'Desactivar modo voz humana' : 'Activar modo voz humana'}
                aria-label={voiceModeEnabled ? 'Desactivar modo voz humana' : 'Activar modo voz humana'}
                aria-pressed={voiceModeEnabled}
                data-testid="floating-voice-toggle"
                style={{
                  backgroundColor: voiceModeEnabled ? 'rgba(212, 163, 115, 0.18)' : 'transparent',
                  border: voiceModeEnabled ? '1px solid rgba(212, 163, 115, 0.55)' : '1px solid transparent',
                  borderRadius: '8px',
                  color: voiceModeEnabled ? 'var(--accent-gold)' : 'var(--text-muted)',
                  cursor: 'pointer',
                  padding: '4px 6px',
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '5px',
                  transition: 'all 0.2s ease',
                }}
              >
                {!voiceModeEnabled ? (
                  <Headphones size={15} />
                ) : voiceState === 'speaking' ? (
                  <span className="voice-wave-bars" aria-hidden="true">
                    <span />
                    <span />
                    <span />
                  </span>
                ) : voiceState === 'thinking' ? (
                  <AudioLines size={14} className="spin" />
                ) : (
                  <>
                    <Mic size={14} />
                    <span className="voice-pulse-dot" aria-hidden="true" />
                  </>
                )}
              </button>
              <button
                type="button"
                onClick={handleReset}
                title="Reiniciar conversación"
                data-testid="floating-reset-btn"
                style={{
                  background: 'none',
                  border: 'none',
                  color: 'var(--text-muted)',
                  cursor: 'pointer',
                  padding: '4px',
                }}
              >
                <RotateCcw size={15} />
              </button>
              <button
                type="button"
                onClick={handleCloseWidget}
                title="Cerrar"
                data-testid="floating-close-btn"
                style={{
                  background: 'none',
                  border: 'none',
                  color: 'var(--text-muted)',
                  cursor: 'pointer',
                  padding: '4px',
                }}
              >
                <X size={18} />
              </button>
            </div>
          </div>

          {/* Barra informativa transitoria mientras el agente ejecuta acciones en la UI */}
          {isExecuting && (
            <div
              style={{
                backgroundColor: 'rgba(212, 163, 115, 0.2)',
                color: 'var(--accent-gold)',
                padding: '6px 12px',
                fontSize: '0.74rem',
                borderBottom: '1px solid var(--border-gold)',
                display: 'flex',
                alignItems: 'center',
                gap: '6px',
                flexShrink: 0,
              }}
            >
              <span>{statusMessage || 'Ejecutando acción...'}</span>
            </div>
          )}

          {/* Historial desplazable de mensajes con formato inline de código e indicador "Consultando sistema..." */}
          <div
            style={{
              flex: 1,
              minHeight: 0,
              overflowY: 'auto',
              padding: '14px',
              display: 'flex',
              flexDirection: 'column',
              gap: '10px',
              backgroundColor: '#120d09',
            }}
          >
            {messages.map((m) => {
              const isUser = m.sender === 'user'
              return (
                <div
                  key={m.id}
                  className={isUser ? 'chat-bubble-user' : 'chat-bubble-assistant'}
                  style={{
                    alignSelf: isUser ? 'flex-end' : 'flex-start',
                    maxWidth: '85%',
                    backgroundColor: isUser ? 'var(--accent-gold)' : 'rgba(255,255,255,0.06)',
                    color: isUser ? '#140e0a' : 'var(--text-primary)',
                    borderRadius: isUser ? '12px 12px 2px 12px' : '12px 12px 12px 2px',
                    padding: '8px 12px',
                    fontSize: '0.84rem',
                    lineHeight: '1.4',
                    border: isUser ? 'none' : '1px solid rgba(255,255,255,0.08)',
                  }}
                >
                  <div style={{ whiteSpace: 'pre-wrap' }}>
                    {m.text.split('\n').map((line, lIdx, arr) => {
                      const parts = line.split(/(`[^`]+`)/g)
                      return (
                        <React.Fragment key={lIdx}>
                          {parts.map((p, pIdx) => {
                            if (p.startsWith('`') && p.endsWith('`')) {
                              return (
                                <code
                                  key={pIdx}
                                  style={{
                                    backgroundColor: 'rgba(255,255,255,0.08)',
                                    padding: '1px 4px',
                                    borderRadius: '3px',
                                  }}
                                >
                                  {p.slice(1, -1)}
                                </code>
                              )
                            }
                            return p
                          })}
                          {lIdx < arr.length - 1 && <br />}
                        </React.Fragment>
                      )
                    })}
                  </div>
                  {m.toolUsed && (
                    <div
                      style={{
                        fontSize: '0.65rem',
                        color: 'var(--accent-gold)',
                        marginTop: '3px',
                      }}
                    >
                      Herramienta: {m.toolUsed}
                    </div>
                  )}
                </div>
              )
            })}
            {loading && (
              <div
                className="chat-bubble-assistant"
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '8px',
                  fontSize: '0.78rem',
                  color: 'var(--accent-gold)',
                  padding: '8px 12px',
                  backgroundColor: 'rgba(255,255,255,0.04)',
                  borderRadius: '12px',
                  alignSelf: 'flex-start',
                }}
              >
                <span style={{ display: 'inline-flex', gap: '4px', alignItems: 'center' }}>
                  <span className="typing-dot" />
                  <span className="typing-dot" />
                  <span className="typing-dot" />
                </span>
                <span>Consultando sistema...</span>
              </div>
            )}
            <div ref={messagesEndRef} />
          </div>

          {/* Carrusel horizontal de consultas rápidas predefinidas para el rol */}
          <div
            style={{
              display: 'flex',
              gap: '6px',
              overflowX: 'auto',
              padding: '8px 12px',
              backgroundColor: '#100b08',
              borderTop: '1px solid rgba(255,255,255,0.05)',
              flexShrink: 0,
            }}
          >
            {roleConfig.chips.map((q, i) => (
              <button
                key={i}
                onClick={() => handleSend(q)}
                style={{
                  fontSize: '0.7rem',
                  padding: '4px 10px',
                  borderRadius: '12px',
                  backgroundColor: 'rgba(255,255,255,0.06)',
                  border: '1px solid rgba(212, 163, 115, 0.25)',
                  color: 'var(--text-secondary)',
                  cursor: 'pointer',
                  whiteSpace: 'nowrap',
                  transition: 'all 0.15s',
                }}
                onMouseEnter={(e) => {
                  e.currentTarget.style.backgroundColor = 'rgba(212, 163, 115, 0.2)'
                  e.currentTarget.style.color = 'var(--text-primary)'
                }}
                onMouseLeave={(e) => {
                  e.currentTarget.style.backgroundColor = 'rgba(255,255,255,0.06)'
                  e.currentTarget.style.color = 'var(--text-secondary)'
                }}
              >
                {q}
              </button>
            ))}
          </div>

          {/* Barra compacta de entrada texto + voz (pausa, Push-to-Talk e interrupción Barge-In) */}
          <VoiceChatInputBar
            value={input}
            liveTranscript={liveTranscript}
            manualTyping={manualTyping}
            onManualChange={(val) => {
              setManualTyping(val.trim().length > 0)
              setInput(val)
              clearLiveTranscript()
              notifyUserTyping(val)
            }}
            onSubmit={() => void handleSend()}
            onInterrupt={() => interruptSpeech({ abortStream: true })}
            voiceModeEnabled={voiceModeEnabled}
            voiceState={voiceState}
            micLevel={micLevel}
            isRecordingVad={isRecordingVad}
            isTranscribing={isTranscribing}
            isMicPaused={isMicPaused}
            isPushToTalkActive={isPushToTalkActive}
            onToggleMicPause={toggleMicPause}
            onStartPushToTalk={startPushToTalk}
            onEndPushToTalk={endPushToTalk}
            voiceNotice={voiceNotice}
            loading={loading}
            defaultPlaceholder={
              isAdmin
                ? 'Consulta métricas o inventario...'
                : isBarista
                ? 'Consulta pedidos o productos...'
                : 'Consulta el menú o tus pedidos...'
            }
            compact
            inputTestId="floating-chat-input"
            boxTestId="floating-voice-input-box"
            sendBtnTestId="floating-chat-send-btn"
            stopBtnTestId="floating-voice-stop-btn"
            micBtnTestId="floating-voice-mic-btn"
          />
        </div>
      )}
    </div>
  )
}

export default FloatingChatWidget
