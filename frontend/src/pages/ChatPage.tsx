import React, { useState, useRef, useEffect } from 'react'
import {
  Coffee,
  ShieldAlert,
  ShieldCheck,
  Wrench,
  Bot,
  User as UserIcon,
  RotateCcw,
  Headphones,
  Mic,
  AudioLines,
} from 'lucide-react'
import { useAuth } from '../context/AuthContext'
import { useCart } from '../context/CartContext'
import chatService, { type ChatMessage, type UIAction } from '../services/chatService'
import useSommelierActionDispatcher from '../hooks/useSommelierActionDispatcher'
import useVoiceAssistant from '../hooks/useVoiceAssistant'
import VoiceChatInputBar from '../components/common/VoiceChatInputBar'

const getNowTime = () => new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })

export const ChatPage: React.FC = () => {
  const { user } = useAuth()
  const { cart, addToCart } = useCart()
  const { dispatchActions } = useSommelierActionDispatcher()

  const userRole = user?.roles?.[0] || 'ROLE_CUSTOMER'
  const isAdmin = userRole === 'ROLE_ADMIN'
  const isBarista = userRole === 'ROLE_BARISTA'

  const roleConfig = isAdmin
    ? {
        title: 'Asistente de Operaciones',
        subtitle: 'Supervisión de catálogo, existencias y pedidos de cafetería en tiempo real',
        welcome: `¡Hola ${user?.username || ''}! ¿Cómo va todo? Dime si necesitas revisar el inventario, ver las ventas de hoy o consultar algún pedido.`,
        suggestions: [
          '¿Cuántos productos tienen registrados?',
          'Reporte de productos con stock bajo',
          'Resumen de ventas y pedidos',
          'Consultar disponibilidad de cafetería',
        ],
      }
    : isBarista
    ? {
        title: 'Asistente de Barra',
        subtitle: 'Consulta de disponibilidad de productos y comandas en tiempo real',
        welcome: `¡Hola ${user?.username || 'colega'}! ¿Cómo va el turno? Si necesitas ver qué pedidos están en preparación o chequear el stock de algo en barra, me avisas.`,
        suggestions: [
          '¿Qué productos hay en el catálogo?',
          'Pedidos en preparación',
          'Consultar stock de bebidas',
          'Ver pedidos pendientes',
        ],
      }
    : {
        title: 'Soporte y Atención',
        subtitle: 'Consulta de menú, recomendaciones y estado de tus pedidos',
        welcome: `¡Hola${user?.username ? ` ${user.username}` : ''}! Qué gusto tenerte en Sistema Café. ¿Qué se te antoja hoy? Puedo recomendarte bebidas, postres o revisar cómo va tu pedido.`,
        suggestions: [
          '¿Qué bebidas calientes tienen disponibles?',
          'Opciones de repostería artesanal',
          'Consultar el estado de mi pedido',
          'Beneficios de lealtad',
        ],
      }

  const [messages, setMessages] = useState<ChatMessage[]>(() => [
    {
      id: 'welcome-1',
      sender: 'assistant',
      text: roleConfig.welcome,
      timestamp: getNowTime(),
      riskLevel: 'SAFE',
    },
  ])
  const [input, setInput] = useState('')
  const [manualTyping, setManualTyping] = useState(false)
  const [loading, setLoading] = useState(false)
  const [statusLabel, setStatusLabel] = useState('Consultando información...')
  const messagesEndRef = useRef<HTMLDivElement>(null)
  const sseAbortRef = useRef<AbortController | null>(null)
  const activeRequestIdRef = useRef<number>(0)
  const handleSendRef = useRef<(messageText?: string) => void | Promise<void>>(() => {})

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
    onAutoSendMessage: (transcript) => handleSendRef.current(transcript),
    onInterruptStream: () => {
      activeRequestIdRef.current += 1
      sseAbortRef.current?.abort()
      sseAbortRef.current = null
      setLoading(false)
    },
    isRequestLoading: loading,
  })

  const scrollToBottom = () => {
    if (typeof messagesEndRef.current?.scrollIntoView === 'function') {
      messagesEndRef.current.scrollIntoView({ behavior: 'smooth' })
    }
  }

  useEffect(() => {
    scrollToBottom()
  }, [messages, loading])

  const handleSend = async (messageText?: string) => {
    const textToSend = (messageText ?? input).trim()
    if (!textToSend || (loading && !voiceModeEnabled)) return

    interruptSpeech({ abortStream: true })

    const reqId = ++activeRequestIdRef.current
    const streamController = new AbortController()
    sseAbortRef.current = streamController
    const voiceTurnId = markThinkingStart()

    const userMsg: ChatMessage = {
      id: `user-${Date.now()}`,
      sender: 'user',
      text: textToSend,
      timestamp: getNowTime(),
    }

    setMessages((prev) => [...prev, userMsg])
    if (!messageText) setInput('')
    setManualTyping(false)
    clearLiveTranscript()
    setLoading(true)
    setStatusLabel('Consultando información...')

    try {
      const currentCart = cart.map((item) => ({
        id: item.product.id,
        name: item.product.name,
        quantity: item.quantity,
        price: Number(item.product.unitPrice ?? item.product.price ?? 0),
      }))

      if (typeof chatService.streamMessage === 'function') {
        const streamMsgId = `assistant-${Date.now()}`
        let inserted = false
        let actionsDispatched = false
        let rafPending = false
        let latestText = ''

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
                  riskLevel: 'SAFE',
                  isStreaming: true,
                },
              ]
            }
            return prev.map((m) => (m.id === streamMsgId ? { ...m, text: textSnapshot } : m))
          })
        }

        const response = await chatService.streamMessage(
          textToSend,
          currentCart,
          {
            onStatus: (st) => {
              if (st.stage === 'executing_tools' && st.tools && st.tools.length > 0) {
                setStatusLabel(`Ejecutando ${st.tools.join(', ')}...`)
              }
            },
            onToken: (delta, accumulated) => {
              latestText = accumulated
              if (activeRequestIdRef.current === reqId) {
                setLoading(false)
              }
              feedStreamDelta(delta, voiceTurnId)
              if (!inserted || typeof window.requestAnimationFrame !== 'function') {
                flushText()
              } else if (!rafPending) {
                rafPending = true
                window.requestAnimationFrame(flushText)
              }
            },
            onUiActions: (actions: UIAction[]) => {
              if (!actionsDispatched && actions.length > 0) {
                actionsDispatched = true
                dispatchActions(actions)
              }
            },
          },
          streamController.signal,
          voiceModeEnabled
        )

        flushStreamSpeech(voiceTurnId)
        markTurnFinished(voiceTurnId)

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

        if (response.tool_results && response.tool_results.length > 0) {
          for (const tr of response.tool_results) {
            if (tr.tool === 'add_to_cart' && tr.success && tr.payload) {
              const qty = Number(tr.payload.quantity) || 1
              addToCart(tr.payload, qty)
            }
          }
        }
        if (!actionsDispatched && response.ui_actions && response.ui_actions.length > 0) {
          dispatchActions(response.ui_actions)
        }
      } else {
        const response = await chatService.sendMessage(textToSend, currentCart, voiceModeEnabled)
        feedStreamDelta(response.reply, voiceTurnId)
        flushStreamSpeech(voiceTurnId)
        markTurnFinished(voiceTurnId)

        const assistantMsg: ChatMessage = {
          id: `assistant-${Date.now()}`,
          sender: 'assistant',
          text: response.reply,
          timestamp: getNowTime(),
          toolUsed: response.toolUsed,
          toolData: response.toolData,
          ui_actions: response.ui_actions,
          riskLevel: response.riskLevel,
          blockedByShield: response.blockedByShield,
        }

        setMessages((prev) => [...prev, assistantMsg])

        if (response.tool_results && response.tool_results.length > 0) {
          for (const tr of response.tool_results) {
            if (tr.tool === 'add_to_cart' && tr.success && tr.payload) {
              const qty = Number(tr.payload.quantity) || 1
              addToCart(tr.payload, qty)
            }
          }
        }

        if (response.ui_actions && response.ui_actions.length > 0) {
          dispatchActions(response.ui_actions)
        }
      }
    } catch (err) {
      if (err instanceof Error && err.name === 'AbortError') {
        markTurnFinished(voiceTurnId)
        setMessages((prev) =>
          prev
            .filter((m) => !(m.isStreaming && !m.text.trim()))
            .map((m) => (m.isStreaming ? { ...m, isStreaming: false } : m))
        )
        return
      }
      markTurnFinished(voiceTurnId)
      setMessages((prev) => [
        ...prev,
        {
          id: `assistant-err-${Date.now()}`,
          sender: 'assistant',
          text:
            err instanceof Error && err.message.trim()
              ? err.message
              : 'Lo siento, ocurrió un error de comunicación con el motor de IA. Por favor intenta nuevamente.',
          timestamp: getNowTime(),
          riskLevel: 'SAFE',
        },
      ])
    } finally {
      if (sseAbortRef.current === streamController) {
        sseAbortRef.current = null
      }
      if (activeRequestIdRef.current === reqId) {
        setLoading(false)
      }
    }
  }

  useEffect(() => {
    handleSendRef.current = handleSend
  })

  const handleReset = () => {
    interruptSpeech({ abortStream: true })
    setInput('')
    setManualTyping(false)
    clearLiveTranscript()
    void chatService.resetSession?.()
    setMessages([
      {
        id: `welcome-${Date.now()}`,
        sender: 'assistant',
        text: '¡Conversación reiniciada! ¿Qué café te gustaría explorar o preparar hoy?',
        timestamp: getNowTime(),
        riskLevel: 'SAFE',
      },
    ])
  }

  return (
    <div
      style={{
        display: 'flex',
        flexDirection: 'column',
        height: 'calc(100vh - 120px)',
        maxHeight: '880px',
      }}
    >
      <div
        className="card"
        style={{
          marginBottom: '16px',
          padding: '16px 20px',
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: '12px',
          backgroundColor: 'var(--bg-card)',
          border: '1px solid var(--border-color)',
          flexShrink: 0,
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
          <div
            style={{
              width: '42px',
              height: '42px',
              borderRadius: '50%',
              backgroundColor: 'rgba(212, 163, 115, 0.15)',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              border: '1px solid var(--accent-gold)',
            }}
          >
            <Bot size={22} color="var(--accent-gold)" />
          </div>
          <div>
            <h1 style={{ fontSize: '1.2rem', fontWeight: 700, margin: 0, color: 'var(--text-primary)' }}>
              {roleConfig.title}
            </h1>
            <p style={{ margin: 0, fontSize: '0.8rem', color: 'var(--text-muted)' }}>
              {roleConfig.subtitle}
            </p>
          </div>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
          <span
            className="badge badge-green"
            style={{ display: 'flex', alignItems: 'center', gap: '6px', fontSize: '0.78rem' }}
          >
            <span className="pulse-dot-green" />
            En Línea
          </span>
          <button
            type="button"
            onClick={() => {
              setManualTyping(false)
              clearLiveTranscript()
              void toggleVoiceMode()
            }}
            className="btn btn-secondary btn-sm"
            title={voiceModeEnabled ? 'Desactivar modo voz humana' : 'Activar modo voz humana'}
            aria-label={voiceModeEnabled ? 'Desactivar modo voz humana' : 'Activar modo voz humana'}
            aria-pressed={voiceModeEnabled}
            data-testid="chatpage-voice-toggle"
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: '6px',
              backgroundColor: voiceModeEnabled ? 'rgba(212, 163, 115, 0.18)' : undefined,
              borderColor: voiceModeEnabled ? 'var(--accent-gold)' : undefined,
              color: voiceModeEnabled ? 'var(--accent-gold)' : undefined,
            }}
          >
            {!voiceModeEnabled ? (
              <Headphones size={14} />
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
            <span>{voiceModeEnabled ? 'Voz Activa' : 'Modo Voz'}</span>
          </button>
          <button
            type="button"
            onClick={handleReset}
            className="btn btn-secondary btn-sm"
            style={{ display: 'flex', alignItems: 'center', gap: '6px' }}
            title="Reiniciar chat"
            data-testid="chatpage-reset-btn"
          >
            <RotateCcw size={14} />
            <span>Limpiar</span>
          </button>
        </div>
      </div>

      <div
        style={{
          display: 'flex',
          gap: '8px',
          overflowX: 'auto',
          paddingBottom: '10px',
          marginBottom: '10px',
          flexShrink: 0,
        }}
      >
        {roleConfig.suggestions.map((sug, idx) => (
          <button
            key={idx}
            onClick={() => handleSend(sug)}
            disabled={loading && !voiceModeEnabled}
            className={`animate-stagger stagger-${Math.min(idx + 1, 12)}`}
            style={{
              padding: '6px 12px',
              borderRadius: '20px',
              backgroundColor: 'rgba(255,255,255,0.05)',
              border: '1px solid rgba(212, 163, 115, 0.25)',
              color: 'var(--text-secondary)',
              fontSize: '0.78rem',
              whiteSpace: 'nowrap',
              cursor: 'pointer',
              transition: 'all 0.2s',
            }}
            onMouseEnter={(e) => {
              e.currentTarget.style.borderColor = 'var(--accent-gold)'
              e.currentTarget.style.color = 'var(--accent-gold)'
            }}
            onMouseLeave={(e) => {
              e.currentTarget.style.borderColor = 'rgba(212, 163, 115, 0.25)'
              e.currentTarget.style.color = 'var(--text-secondary)'
            }}
          >
            {sug}
          </button>
        ))}
      </div>

      <div
        className="card"
        style={{
          flex: 1,
          minHeight: 0,
          overflowY: 'auto',
          padding: '20px',
          display: 'flex',
          flexDirection: 'column',
          gap: '18px',
          backgroundColor: '#120d0a',
          border: '1px solid var(--border-color)',
        }}
      >
        {messages.map((msg) => {
          const isUser = msg.sender === 'user'
          const isBlocked = msg.blockedByShield

          return (
            <div
              key={msg.id}
              className={isUser ? 'chat-bubble-user' : 'chat-bubble-assistant'}
              style={{
                display: 'flex',
                flexDirection: 'column',
                alignItems: isUser ? 'flex-end' : 'flex-start',
                maxWidth: '85%',
                alignSelf: isUser ? 'flex-end' : 'flex-start',
              }}
            >
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: '6px',
                  marginBottom: '4px',
                  fontSize: '0.72rem',
                  color: 'var(--text-muted)',
                }}
              >
                {isUser ? (
                  <>
                    <span>{user?.username || 'Tú'}</span>
                    <UserIcon size={12} />
                  </>
                ) : (
                  <>
                    <Coffee size={12} color="var(--accent-gold)" />
                    <span style={{ color: 'var(--accent-gold)', fontWeight: 600 }}>
                      Asistente
                    </span>
                  </>
                )}
                <span>• {msg.timestamp}</span>
              </div>

              <div
                style={{
                  padding: '14px 18px',
                  borderRadius: isUser ? '16px 16px 2px 16px' : '16px 16px 16px 2px',
                  backgroundColor: isUser
                    ? 'var(--accent-gold)'
                    : isBlocked
                    ? 'rgba(230, 57, 70, 0.15)'
                    : 'var(--bg-card)',
                  color: isUser ? '#1a120c' : 'var(--text-primary)',
                  fontWeight: isUser ? 600 : 400,
                  fontSize: '0.92rem',
                  lineHeight: '1.5',
                  border: isBlocked
                    ? '1px solid var(--accent-red)'
                    : isUser
                    ? 'none'
                    : '1px solid var(--border-color)',
                  boxShadow: 'var(--shadow-sm)',
                  whiteSpace: 'pre-line',
                }}
              >
                {msg.text.split('\n').map((line, lIdx, arr) => {
                  const parts = line.split(/(\*\*[^*]+\*\*|`[^`]+`)/g)
                  return (
                    <React.Fragment key={lIdx}>
                      {parts.map((p, pIdx) => {
                        if (p.startsWith('**') && p.endsWith('**')) {
                          return <strong key={pIdx}>{p.slice(2, -2)}</strong>
                        }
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

              {!isUser && !msg.isStreaming && (msg.toolUsed || msg.riskLevel) && (
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: '8px',
                    marginTop: '6px',
                    flexWrap: 'wrap',
                  }}
                >
                  {msg.toolUsed && (
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: '4px',
                        fontSize: '0.7rem',
                        padding: '2px 8px',
                        borderRadius: '10px',
                        backgroundColor: 'rgba(212, 163, 115, 0.2)',
                        color: 'var(--accent-gold)',
                        border: '1px solid rgba(212, 163, 115, 0.3)',
                      }}
                    >
                      <Wrench size={11} />
                      Tool: <strong>{msg.toolUsed}</strong>
                    </span>
                  )}

                  {isBlocked ? (
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: '4px',
                        fontSize: '0.7rem',
                        padding: '2px 8px',
                        borderRadius: '10px',
                        backgroundColor: 'rgba(230, 57, 70, 0.2)',
                        color: 'var(--accent-red)',
                        border: '1px solid var(--accent-red)',
                        fontWeight: 700,
                      }}
                    >
                      <ShieldAlert size={12} />
                      Ataque Bloqueado ({msg.riskLevel})
                    </span>
                  ) : (
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: '4px',
                        fontSize: '0.7rem',
                        padding: '2px 8px',
                        borderRadius: '10px',
                        backgroundColor: 'rgba(42, 157, 143, 0.15)',
                        color: 'var(--accent-green)',
                      }}
                    >
                      <ShieldCheck size={11} />
                      Safe Guard
                    </span>
                  )}
                </div>
              )}
            </div>
          )
        })}

        {loading && (
          <div
            className="chat-bubble-assistant"
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: '8px',
              color: 'var(--text-muted)',
              fontSize: '0.85rem',
              padding: '10px',
            }}
          >
            <Coffee size={16} color="var(--accent-gold)" className="spin" />
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
              <span className="typing-dot" />
              <span className="typing-dot" />
              <span className="typing-dot" />
            </span>
            <span>{statusLabel}</span>
          </div>
        )}

        <div ref={messagesEndRef} />
      </div>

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
        defaultPlaceholder="Escribe tu consulta (ej. 'cuántos productos hay registrados')..."
        compact={false}
        inputTestId="chat-input"
        boxTestId="chatpage-voice-input-box"
        sendBtnTestId="chat-send-btn"
        stopBtnTestId="chatpage-voice-stop-btn"
        micBtnTestId="chatpage-voice-mic-btn"
      />
    </div>
  )
}

export default ChatPage
