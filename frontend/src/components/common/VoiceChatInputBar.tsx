import React, { useEffect, useRef } from 'react'
import { AudioLines, Mic, MicOff, Send, Square } from 'lucide-react'
import type { VoiceState } from '../../hooks/useVoiceAssistant'

/**
 * Propiedades del componente de entrada multimodal {@link VoiceChatInputBar}.
 * Integra texto manual, transcripción de voz en vivo (`liveTranscript`), indicadores
 * reactivos al nivel de micrófono (`micLevel`), pausa de captura y gestos Push-to-Talk.
 */
export interface VoiceChatInputBarProps {
  value: string
  liveTranscript: string
  manualTyping: boolean
  onManualChange: (nextVal: string) => void
  onSubmit: () => void
  onInterrupt: () => void
  voiceModeEnabled: boolean
  voiceState: VoiceState
  micLevel: number
  isRecordingVad: boolean
  isTranscribing: boolean
  isMicPaused?: boolean
  isPushToTalkActive?: boolean
  onToggleMicPause?: () => void
  onStartPushToTalk?: () => void
  onEndPushToTalk?: () => void
  voiceNotice: string | null
  loading: boolean
  defaultPlaceholder: string
  compact?: boolean
  inputTestId: string
  boxTestId: string
  sendBtnTestId: string
  stopBtnTestId: string
  micBtnTestId?: string
}

/**
 * Resuelve el texto guía (placeholder) del campo según la prioridad de estados de voz:
 * modo texto -> Push-to-Talk activo -> micrófono pausado -> pensando -> hablando -> escucha libre.
 */
function resolveDynamicPlaceholder(
  voiceModeEnabled: boolean,
  voiceState: VoiceState,
  isMicPaused: boolean,
  isPushToTalkActive: boolean,
  defaultPlaceholder: string
): string {
  if (!voiceModeEnabled) return defaultPlaceholder
  if (isPushToTalkActive) return 'Suelta para enviar...'
  if (isMicPaused) return 'Micrófono en pausa · clic o mantén para hablar'
  if (voiceState === 'thinking') return 'Pensando...'
  if (voiceState === 'speaking') return 'Hablando... habla o escribe para interrumpir'
  return 'Habla ahora...'
}

/**
 * Barra unificada de entrada para chat y asistente de voz compartida por `ChatPage` y
 * `FloatingChatWidget`. Gestiona:
 * - Visualización reactiva de onda de audio (`micLevel`) y resplandor de borde.
 * - Transición entre texto escrito manualmente y dictado en vivo (`liveTranscript`).
 * - Botón inteligente de micrófono con doble gesto: clic corto (pausar/reanudar escucha)
 *   y pulsación sostenida mayor a 260ms (Push-to-Talk con liberación segura anti-cuelgues).
 * - Botón explícito de interrupción (Barge-In) cuando el asistente está hablando (`speaking`).
 */
export const VoiceChatInputBar: React.FC<VoiceChatInputBarProps> = ({
  value,
  liveTranscript,
  manualTyping,
  onManualChange,
  onSubmit,
  onInterrupt,
  voiceModeEnabled,
  voiceState,
  micLevel,
  isRecordingVad,
  isTranscribing,
  isMicPaused = false,
  isPushToTalkActive = false,
  onToggleMicPause,
  onStartPushToTalk,
  onEndPushToTalk,
  voiceNotice,
  loading,
  defaultPlaceholder,
  compact = false,
  inputTestId,
  boxTestId,
  sendBtnTestId,
  stopBtnTestId,
  micBtnTestId,
}) => {
  // Temporizador para distinguir clic corto (toggle pausa) de pulsación larga (Push-to-Talk > 260ms)
  const holdTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  // Marca si el gesto actual superó el umbral de retención para ignorar el evento onClick posterior
  const wasHoldRef = useRef(false)

  // Anti-cuelgues: limpia el temporizador de retención si el componente se desmonta a mitad del gesto
  useEffect(() => {
    return () => {
      if (holdTimerRef.current !== null) {
        clearTimeout(holdTimerRef.current)
      }
    }
  }, [])

  // Prioriza la transcripción en vivo si el modo voz está activo y el usuario no escribe manualmente
  const displayValue = voiceModeEnabled && !manualTyping && liveTranscript ? liveTranscript : value
  // En modo voz manos libres oculta "Enviar" salvo cuando el usuario teclea texto manual no vacío
  const showSendButton = !voiceModeEnabled || (manualTyping && value.trim().length > 0)
  const placeholder = resolveDynamicPlaceholder(
    voiceModeEnabled,
    voiceState,
    isMicPaused,
    isPushToTalkActive,
    defaultPlaceholder
  )

  // Un micrófono pausado deja de estar silenciado temporalmente mientras Push-to-Talk esté oprimido
  const effectiveMuted = isMicPaused && !isPushToTalkActive
  // Intensidad visual del resplandor dorado modulada en tiempo real por el nivel RMS del micrófono
  const glowSpread = effectiveMuted ? 6 : Math.round(10 + micLevel * 18)
  const glowAlpha = effectiveMuted ? '0.16' : (0.28 + micLevel * 0.42).toFixed(2)
  // Factores de escala por barra para dar forma orgánica al ecualizador de tres barras
  const barMultipliers = [0.65, 1.0, 0.78]

  // Paso 1 del gesto de micrófono: al presionar inicia ventana de 260ms para activar Push-to-Talk
  const handleMicPointerDown = () => {
    if (!voiceModeEnabled || !onStartPushToTalk) return
    wasHoldRef.current = false
    if (holdTimerRef.current !== null) {
      clearTimeout(holdTimerRef.current)
    }
    holdTimerRef.current = setTimeout(() => {
      holdTimerRef.current = null
      wasHoldRef.current = true
      onStartPushToTalk()
    }, 260)
  }

  // Paso 2 del gesto (anti-cuelgues): al soltar, salir del botón o cancelar puntero cierra Push-to-Talk
  const handleMicPointerRelease = () => {
    if (holdTimerRef.current !== null) {
      clearTimeout(holdTimerRef.current)
      holdTimerRef.current = null
    }
    if (wasHoldRef.current) {
      onEndPushToTalk?.()
    }
  }

  // Paso 3 del gesto: si hubo Push-to-Talk consume la bandera; si fue toque rápido alterna pausa del mic
  const handleMicClick = () => {
    if (wasHoldRef.current) {
      wasHoldRef.current = false
      return
    }
    onToggleMicPause?.()
  }

  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        onSubmit()
      }}
      style={{
        flexShrink: 0,
        ...(compact
          ? {
              padding: '10px 12px',
              borderTop: '1px solid rgba(255,255,255,0.08)',
              backgroundColor: '#17100b',
            }
          : {
              marginTop: '14px',
            }),
      }}
    >
      {/* Caja contenedora con borde reactivo a voz activa, pausa o nivel de audio */}
      <div
        data-testid={boxTestId}
        className={voiceModeEnabled && !effectiveMuted ? 'voice-input-box-active' : undefined}
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: compact ? '6px' : '8px',
          width: '100%',
          borderRadius: compact ? '10px' : '12px',
          padding: compact ? '4px 6px' : '6px 10px',
          backgroundColor: compact ? '#120d09' : 'var(--bg-card)',
          border: voiceModeEnabled
            ? effectiveMuted
              ? '1px dashed rgba(212, 163, 115, 0.45)'
              : '1.5px solid #d4a373'
            : '1px solid rgba(255, 255, 255, 0.12)',
          boxShadow: voiceModeEnabled
            ? `0 0 ${glowSpread}px rgba(212, 163, 115, ${glowAlpha})`
            : undefined,
          transition: 'border-color 0.2s ease, box-shadow 0.15s ease',
        }}
      >
        {/* Indicador izquierdo de actividad acústica (spinner en thinking o barras reactivas en escucha) */}
        {voiceModeEnabled && (
          <div
            aria-hidden="true"
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              paddingLeft: '4px',
              flexShrink: 0,
              opacity: effectiveMuted ? 0.35 : 1,
            }}
          >
            {voiceState === 'thinking' ? (
              <AudioLines size={compact ? 14 : 16} color="#d4a373" className="spin" />
            ) : (
              <span className="voice-wave-bars">
                {barMultipliers.map((mult, idx) => (
                  <span
                    key={idx}
                    style={
                      effectiveMuted
                        ? { animation: 'none', transform: 'scaleY(0.32)', opacity: 0.5 }
                        : (voiceState === 'listening' || isRecordingVad || isTranscribing || isPushToTalkActive) &&
                          micLevel > 0.02
                        ? {
                            animation: 'none',
                            transform: `scaleY(${Math.min(1.25, 0.35 + micLevel * mult * 0.95).toFixed(2)})`,
                            opacity: 0.95,
                          }
                        : undefined
                    }
                  />
                ))}
              </span>
            )}
          </div>
        )}

        {/* Campo de texto multimodal: bloqueado durante loading solo si el modo voz está apagado (en voz permite Barge-In al escribir) */}
        <input
          type="text"
          aria-label="Escribir consulta al asistente virtual"
          style={{
            flex: 1,
            minWidth: 0,
            background: 'transparent',
            border: 'none',
            outline: 'none',
            color: 'var(--text-primary)',
            padding: compact ? '6px 6px' : '8px 8px',
            fontSize: compact ? '0.85rem' : '0.95rem',
          }}
          placeholder={placeholder}
          value={displayValue}
          onChange={(e) => onManualChange(e.target.value)}
          disabled={loading && !voiceModeEnabled}
          data-testid={inputTestId}
        />

        {/* Botón de interrupción explícita (Barge-In) visible cuando el TTS está reproduciendo respuesta */}
        {voiceModeEnabled && voiceState === 'speaking' && !showSendButton && (
          <button
            type="button"
            onClick={onInterrupt}
            data-testid={stopBtnTestId}
            style={{
              backgroundColor: 'rgba(212, 163, 115, 0.2)',
              border: '1px solid rgba(212, 163, 115, 0.5)',
              borderRadius: '8px',
              color: '#d4a373',
              fontSize: compact ? '0.72rem' : '0.78rem',
              padding: compact ? '4px 8px' : '5px 10px',
              display: 'inline-flex',
              alignItems: 'center',
              gap: '5px',
              cursor: 'pointer',
              flexShrink: 0,
            }}
          >
            <Square size={compact ? 10 : 12} fill="currentColor" />
            <span>Detener</span>
          </button>
        )}

        {/* Botón dual de micrófono: clic para Pausar/Reanudar o mantener presionado para Push-to-Talk */}
        {voiceModeEnabled && voiceState !== 'speaking' && !showSendButton && (
          <button
            type="button"
            onClick={handleMicClick}
            onPointerDown={handleMicPointerDown}
            onPointerUp={handleMicPointerRelease}
            onPointerLeave={handleMicPointerRelease}
            onPointerCancel={handleMicPointerRelease}
            title={effectiveMuted ? 'Reanudar micrófono' : 'Pausar micrófono'}
            aria-label={effectiveMuted ? 'Reanudar micrófono' : 'Pausar micrófono'}
            aria-pressed={effectiveMuted}
            data-testid={micBtnTestId}
            style={{
              backgroundColor: isPushToTalkActive
                ? 'rgba(212, 163, 115, 0.35)'
                : effectiveMuted
                ? 'rgba(255, 255, 255, 0.05)'
                : 'transparent',
              border: isPushToTalkActive
                ? '1px solid #d4a373'
                : '1px solid rgba(212, 163, 115, 0.25)',
              borderRadius: '8px',
              color: effectiveMuted ? 'var(--text-muted)' : '#d4a373',
              display: 'inline-flex',
              alignItems: 'center',
              justifyContent: 'center',
              padding: compact ? '4px 6px' : '5px 7px',
              opacity: isPushToTalkActive || isRecordingVad || micLevel > 0.04 ? 1 : 0.85,
              cursor: 'pointer',
              flexShrink: 0,
              transition: 'all 0.15s ease',
            }}
          >
            {effectiveMuted ? <MicOff size={compact ? 15 : 17} /> : <Mic size={compact ? 15 : 17} />}
          </button>
        )}

        {/* Botón de envío manual visible en modo texto o al redactar manualmente en modo voz */}
        {showSendButton && (
          <button
            type="submit"
            aria-label="Enviar mensaje"
            title="Enviar mensaje"
            className={compact ? 'btn btn-primary btn-sm' : 'btn btn-primary'}
            style={{
              padding: compact ? '7px 11px' : '8px 16px',
              display: 'inline-flex',
              alignItems: 'center',
              gap: '6px',
              flexShrink: 0,
            }}
            disabled={(loading && !voiceModeEnabled) || !value.trim()}
            data-testid={sendBtnTestId}
          >
            <Send size={compact ? 14 : 17} />
            {!compact && <span>Enviar</span>}
          </button>
        )}
      </div>

      {/* Aviso inferior de estado/permisos del subsistema de voz (p. ej. micrófono bloqueado o fallback STT) */}
      {voiceModeEnabled && voiceNotice && (
        <div
          style={{
            marginTop: '4px',
            paddingLeft: '4px',
            fontSize: '0.68rem',
            color: 'var(--accent-gold)',
            opacity: 0.88,
          }}
        >
          {voiceNotice}
        </div>
      )}
    </form>
  )
}

export default VoiceChatInputBar
