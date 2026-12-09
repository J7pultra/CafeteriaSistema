import { useCallback, useEffect, useRef, useState } from 'react'
import { transcribeAudioBlob } from '../services/sttService'
import { fetchSentenceAudioBlob, selectSpanishSpeechVoice } from '../services/ttsService'

/**
 * Estados de la máquina de estados finita (FSM) del asistente conversacional por voz.
 * - `'off'`: Modo voz desactivado (micrófono y cola TTS liberados).
 * - `'listening'`: Escucha activa esperando turno del usuario (Web Speech API o VAD).
 * - `'thinking'`: Turno enviado al LLM; esperando/consumiendo stream SSE antes del primer audio.
 * - `'speaking'`: Reproduciendo síntesis de voz mientras monitorea interrupciones (barge-in).
 */
export type VoiceState = 'off' | 'listening' | 'thinking' | 'speaking'

/**
 * Motor activo de reconocimiento de voz (Speech-to-Text).
 * - `'speech-api'`: API nativa del navegador (`SpeechRecognition` / `webkitSpeechRecognition`).
 * - `'whisper-vad'`: Respaldo local robusto mediante Web Audio VAD + MediaRecorder + Faster-Whisper.
 */
export type SttMode = 'speech-api' | 'whisper-vad'

/**
 * Estado del permiso de acceso al micrófono del usuario.
 */
export type MicPermissionState = 'prompt' | 'granted' | 'denied' | 'unsupported'

/**
 * Contrato mínimo tipado para alternativas de Web Speech API (compatibilidad multi-navegador).
 */
interface SpeechRecognitionAlternativeLike {
  transcript: string
  confidence?: number
}

/**
 * Resultado parcial o final emitido por `SpeechRecognition`.
 */
interface SpeechRecognitionResultLike {
  isFinal: boolean
  length: number
  [index: number]: SpeechRecognitionAlternativeLike
}

/**
 * Lista indexable de resultados acumulados dentro de una sesión de reconocimiento.
 */
interface SpeechRecognitionResultListLike {
  length: number
  [index: number]: SpeechRecognitionResultLike
}

/**
 * Evento `onresult` recibido desde la API de reconocimiento del navegador.
 */
interface SpeechRecognitionEventLike {
  resultIndex?: number
  results: SpeechRecognitionResultListLike
}

/**
 * Evento `onerror` con el código estandarizado del navegador (`network`, `not-allowed`, etc.).
 */
interface SpeechRecognitionErrorEventLike {
  error: string
}

/**
 * Interfaz mínima desacoplada para instancias nativas de `SpeechRecognition`.
 */
interface SpeechRecognitionLike {
  continuous: boolean
  interimResults: boolean
  maxAlternatives: number
  lang: string
  onresult: ((ev: SpeechRecognitionEventLike) => void) | null
  onerror: ((ev: SpeechRecognitionErrorEventLike) => void) | null
  onend: (() => void) | null
  start: () => void
  stop: () => void
  abort?: () => void
}

type SpeechRecognitionCtor = new () => SpeechRecognitionLike

/**
 * Elemento encolado en la tubería FIFO de reproducción TTS por oración.
 * Asocia el texto original, su promesa pre-descargada del Blob MP3 y su `AbortController`
 * junto con identificadores de turno (`turnId`) y generación (`genId`) para descartar audio obsoleto.
 */
interface QueuedSpeechItem {
  id: number
  turnId: number
  genId: number
  sentence: string
  blobPromise: Promise<Blob | null>
  abortController: AbortController
}

/**
 * Opciones de configuración e integración para el hook `useVoiceAssistant`.
 */
export interface UseVoiceAssistantOptions {
  /** Callback invocado automáticamente cuando finaliza un turno válido de habla del usuario. */
  onAutoSendMessage: (transcript: string) => void | Promise<void>
  /** Callback opcional para abortar el stream SSE en curso cuando ocurre barge-in o apagado. */
  onInterruptStream?: () => void
  /** Indica si existe una petición de chat actualmente en vuelo. */
  isRequestLoading?: boolean
  /** Identificador opcional de voz neuronal preferida enviado al endpoint `/api/tts/stream`. */
  preferredVoice?: string
}

/** Ventana base de silencio tras el último habla detectado antes de auto-enviar el turno (ms). */
const BASE_SILENCE_AUTO_SEND_MS = 1450
/** Extensión de gracia cuando la frase termina en un conector incompleto (total 2200ms). */
const DANGLING_CONNECTOR_GRACE_MS = 750 // Total 2200ms when sentence ends in incomplete connector
/** Tiempo máximo con voz activa sin resultados de SpeechRecognition antes de conmutar a Whisper-VAD. */
const SILENT_SPEECH_API_FALLBACK_MS = 2500
/** Periodo de muestreo del lazo VAD sobre `AnalyserNode` (20 Hz = cada 50ms). */
const VAD_TICK_MS = 50
/** Piso mínimo absoluto de energía RMS para considerar actividad vocal humana. */
const MIN_SPEECH_RMS = 0.028
/** Multiplicador aplicado sobre el piso de ruido ambiental calibrado para el umbral dinámico. */
const AMBIENT_MULTIPLIER = 2.4
/** Duración de la ventana inicial de calibración del ruido de fondo (`ambientNoiseFloor`). */
const AMBIENT_CALIBRATION_MS = 600
/** Duración mínima de voz sostenida requerida para disparar grabación VAD o barge-in (evita clics/golpes). */
const VAD_SUSTAINED_VOICE_MS = 300
/** Duración mínima de grabación válida para evitar enviar micro-fragmentos espurios a Whisper. */
const VAD_MIN_RECORDING_MS = 300
/** Tamaño temporal de fragmentación (`timeslice`) de `MediaRecorder` para vista previa incremental. */
const RECORDER_TIMESLICE_MS = 400
/** Intervalo del sondeo `single-flight` para transcripción intermedia en vivo durante grabación VAD. */
const INTERIM_POLL_MS = 750

/** Conectores/artículos en español que sugieren que el usuario aún no termina su idea. */
const DANGLING_CONNECTORS = new Set([
  'de', 'del', 'el', 'la', 'los', 'las', 'un', 'una', 'unos', 'unas',
  'a', 'al', 'en', 'con', 'sin', 'por', 'para', 'que', 'y', 'o', 'mi', 'tu', 'su', 'me',
])

/** Monosílabos, muletillas o palabras vacías filtradas si aparecen aisladas como ruido. */
const NOISE_OR_STOPWORD_SINGLES = new Set([
  'a', 'ah', 'ahh', 'al', 'con', 'de', 'del', 'eh', 'ehh', 'el', 'en',
  'es', 'este', 'hm', 'hmm', 'la', 'las', 'le', 'lo', 'los', 'me',
  'mi', 'mm', 'mmm', 'ni', 'no', 'o', 'oh', 'ooh', 'para', 'pero',
  'por', 'pues', 'que', 'se', 'si', 'sin', 'su', 'te', 'tu', 'u',
  'uh', 'um', 'umm', 'un', 'una', 'uno', 'y', 'ya',
])

/**
 * Valida si una transcripción representa un turno conversacional legítimo y no ruido ambiental
 * o alucinación repetitiva del decodificador STT.
 *
 * Paso 1: Normaliza diacríticos y extrae tokens alfanuméricos.
 * Paso 2: Exige al menos 3 caracteres útiles y descarta muletillas/stopwords aisladas.
 * Paso 3: Detecta bucles de 1 o 2 palabras repetidas 3 veces consecutivas (alucinación clásica de Whisper).
 */
export function isValidSpeechTurn(text: string): boolean {
  const trimmed = text.trim()
  if (!trimmed) return false
  // Paso 1: Normalizar a minúsculas sin tildes para comparación robusta
  const normalized = trimmed
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
  const words = normalized.match(/[a-z0-9]+/g) || []
  if (words.length === 0) return false
  // Paso 2: Filtrar fragmentos mínimos o muletillas de una sola palabra
  const usefulChars = words.join('')
  if (usefulChars.length < 3) return false
  if (words.length === 1 && NOISE_OR_STOPWORD_SINGLES.has(words[0])) return false

  // Paso 3: Guard against evident 1-2 word loops (repeated 3+ times consecutively)
  for (let n = 1; n <= 2; n++) {
    if (words.length >= n * 3) {
      for (let i = 0; i <= words.length - n * 3; i++) {
        let allEqual = true
        for (let k = 0; k < n; k++) {
          if (words[i + k] !== words[i + n + k] || words[i + k] !== words[i + 2 * n + k]) {
            allEqual = false
            break
          }
        }
        if (allEqual) return false
      }
    }
  }
  return true
}

/**
 * Determina si la transcripción parcial termina en un conector o artículo abierto en español
 * para extender la ventana de silencio (`+750ms`) antes del envío automático.
 */
function endsWithIncompleteConnector(text: string): boolean {
  const clean = text
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[.,;:!?¿¡"']+$/g, '')
    .trim()
  if (!clean) return false
  const parts = clean.split(/\s+/)
  const lastWord = parts[parts.length - 1] || ''
  return DANGLING_CONNECTORS.has(lastWord)
}

/**
 * Resuelve de forma segura el constructor `SpeechRecognition` o `webkitSpeechRecognition`.
 */
function getSpeechRecognitionCtor(): SpeechRecognitionCtor | null {
  if (typeof window === 'undefined') return null
  const win = window as unknown as {
    SpeechRecognition?: SpeechRecognitionCtor
    webkitSpeechRecognition?: SpeechRecognitionCtor
  }
  return win.SpeechRecognition || win.webkitSpeechRecognition || null
}

/**
 * Selecciona el primer códec MIME soportado por `MediaRecorder` priorizando Opus sobre WebM/Ogg.
 */
function pickSupportedRecorderMime(): string | undefined {
  if (typeof MediaRecorder === 'undefined' || typeof MediaRecorder.isTypeSupported !== 'function') {
    return undefined
  }
  for (const mime of ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/mp4']) {
    if (MediaRecorder.isTypeSupported(mime)) return mime
  }
  return undefined
}

/**
 * Comprueba que un fragmento extraído del stream contenga al menos un carácter alfanumérico
 * pronunciable (evita sintetizar puntuación o formato Markdown puro).
 */
function isSpeakableFragment(text: string): boolean {
  const stripped = text.replace(/[`*_#|~\->\s]/g, '')
  return /[a-zA-Z0-9áéíóúüñÁÉÍÓÚÜÑ]/.test(stripped)
}

/**
 * Segmenta el búfer de tokens SSE en oraciones completas para síntesis TTS de baja latencia.
 *
 * Paso 1: Si el búfer aún no alcanza `minChars`, espera más tokens del LLM.
 * Paso 2: Busca fronteras naturales (`.`, `!`, `?`, `:+\n`, saltos de línea) evitando cortar decimales.
 * Paso 3: Si el texto supera 180 caracteres sin pausa fuerte, corta por cláusula (`,`, `;`, `:`) o espacio.
 */
function extractNextSentence(buffer: string, minChars: number): { sentence: string; rest: string } | null {
  if (buffer.length < minChars) return null

  // Paso 1: Priorizar límite natural de oración sin partir números decimales (lookbehind `(?<!\d)`)
  const boundaryRegex = new RegExp(
    `^([\\s\\S]{${minChars},}?(?:(?<!\\d)\\.(?=\\s)|[!?]+(?=\\s|$)|:\\s*\\n|\\n{1,}))([\\s\\S]*)$`
  )
  const match = buffer.match(boundaryRegex)
  if (match) {
    return { sentence: match[1].trim(), rest: match[2] }
  }

  // Paso 2: Corte de seguridad en enumeraciones o párrafos largos (>= 180 caracteres)
  if (buffer.length >= 180) {
    const clauseMatch = buffer.match(/^([\s\S]{80,180}[,;:])\s+([\s\S]*)$/)
    if (clauseMatch) {
      return { sentence: clauseMatch[1].trim(), rest: clauseMatch[2] }
    }
    const splitIdx = buffer.lastIndexOf(' ', 180)
    if (splitIdx >= 60) {
      return { sentence: buffer.slice(0, splitIdx).trim(), rest: buffer.slice(splitIdx + 1) }
    }
  }

  return null
}

/**
 * Filtro anti-falsos positivos para interrupción por voz (`barge-in`) durante `SpeechRecognition`.
 * Exige al menos 2 palabras válidas o una palabra suficientemente larga/confirmada como final.
 */
function isMeaningfulUserInterrupt(transcript: string, hasFinal: boolean): boolean {
  const clean = transcript.trim()
  if (!clean) return false
  if (!isValidSpeechTurn(clean)) return false
  const words = clean.split(/\s+/).filter((w) => /[a-zA-ZáéíóúüñÁÉÍÓÚÜÑ]{2,}/.test(w))
  if (words.length >= 2) return true
  if (hasFinal && clean.length >= 4 && words.length >= 1) return true
  if (clean.length >= 8 && words.length >= 1) return true
  return false
}

/**
 * Hook integral de asistencia conversacional por voz bidireccional (Full-Duplex con Barge-In).
 *
 * Coordina cuatro subsistemas sincronizados:
 * 1. **Captura y acondicionamiento de audio (Web Audio API)**: Filtro paso banda `150-3600 Hz`,
 *    calibración adaptativa de piso de ruido ambiental (`ambientFloorRef` en `600ms`) y cálculo RMS.
 * 2. **Reconocimiento híbrido de voz (STT)**: Web Speech API primaria con conmutación automática
 *    transparente a `whisper-vad` (`MediaRecorder` + `/api/stt/transcribe`) ante entornos silenciosos
 *    (p. ej. Brave) o errores de red/servicio, incluyendo sondeo intermedio *single-flight*.
 * 3. **Síntesis en streaming por oración (TTS)**: Segmentación incremental del flujo SSE en cola FIFO,
 *    pre-descarga paralela de audio neuronal (`/api/tts/stream`) con `AbortController` y respaldo
 *    automático a `window.speechSynthesis`.
 * 4. **Barge-In (interrupción inmediata)**: Detección de habla sostenida (`>= 300ms`), Push-to-Talk o
 *    escritura manual por teclado para abortar generación SSE y reproducción en curso al instante.
 */
export function useVoiceAssistant(options: UseVoiceAssistantOptions) {
  const { onAutoSendMessage, onInterruptStream, isRequestLoading = false, preferredVoice } = options

  const [voiceModeEnabled, setVoiceModeEnabledState] = useState(false)
  const [voiceState, setVoiceState] = useState<VoiceState>('off')
  const [sttMode, setSttMode] = useState<SttMode>('speech-api')
  const [liveTranscript, setLiveTranscript] = useState('')
  const [micPermissionState, setMicPermissionState] = useState<MicPermissionState>('prompt')
  const [micLevel, setMicLevel] = useState(0)
  const [isRecordingVad, setIsRecordingVad] = useState(false)
  const [isTranscribing, setIsTranscribing] = useState(false)
  const [isMicPaused, setIsMicPaused] = useState(false)
  const [isPushToTalkActive, setIsPushToTalkActive] = useState(false)
  const [voiceNotice, setVoiceNotice] = useState<string | null>(null)

  // Referencias mutables sincronizadas para evitar cierres obsoletos (stale closures) en timers/callbacks
  const voiceModeEnabledRef = useRef(false)
  const voiceStateRef = useRef<VoiceState>('off')
  const sttModeRef = useRef<SttMode>('speech-api')
  const micPermissionRef = useRef<MicPermissionState>('prompt')
  const isMicPausedRef = useRef(false)
  const isPushToTalkActiveRef = useRef(false)
  const pttPrePauseStateRef = useRef(false)
  const isRequestLoadingRef = useRef(isRequestLoading)
  const onAutoSendRef = useRef(onAutoSendMessage)
  const onInterruptStreamRef = useRef(onInterruptStream)
  const startSpeechRecognitionRef = useRef<() => void>(() => {})

  useEffect(() => {
    isRequestLoadingRef.current = isRequestLoading
    onAutoSendRef.current = onAutoSendMessage
    onInterruptStreamRef.current = onInterruptStream
  }, [isRequestLoading, onAutoSendMessage, onInterruptStream])

  // Control de generaciones/turnos TTS para invalidación atómica tras barge-in
  const activeGenRef = useRef(0)
  const activeTurnIdRef = useRef(0)
  const queueItemSeqRef = useRef(0)
  const sentenceBufferRef = useRef('')
  const turnFinishedRef = useRef(true)

  // Cola de reproducción FIFO y registro de Object URLs para liberación segura de memoria
  const playbackQueueRef = useRef<QueuedSpeechItem[]>([])
  const pendingControllersRef = useRef<Set<AbortController>>(new Set())
  const isDrainingRef = useRef(false)
  const currentAudioRef = useRef<HTMLAudioElement | null>(null)
  const createdUrlsRef = useRef<Set<string>>(new Set())
  const playbackCancelResolveRef = useRef<(() => void) | null>(null)

  // Referencias del motor SpeechRecognition
  const mediaStreamRef = useRef<MediaStream | null>(null)
  const recognitionRef = useRef<SpeechRecognitionLike | null>(null)
  const silenceTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const restartTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const consumedResultsRef = useRef(0)
  const pendingAutoSendTextRef = useRef('')
  const recogLangRef = useRef('es-EC')
  const speechApiGotResultRef = useRef(false)
  const speechApiBlockedRef = useRef(false)

  // Referencias de Web Audio API, puerta adaptativa de ruido ambiental y grabación VAD/Whisper
  const audioCtxRef = useRef<AudioContext | null>(null)
  const analyserRef = useRef<AnalyserNode | null>(null)
  const vadTimerRef = useRef<ReturnType<typeof setInterval> | null>(null)
  const vadSpeechActiveMsRef = useRef(0)
  const vadSilenceAfterSpeechMsRef = useRef(0)
  const speechApiNoResultActiveAudioMsRef = useRef(0)
  const ambientFloorRef = useRef(0.012)
  const calibrationElapsedMsRef = useRef(0)
  const calibrationSamplesRef = useRef<number[]>([])
  const mediaRecorderRef = useRef<MediaRecorder | null>(null)
  const recordedChunksRef = useRef<BlobPart[]>([])
  const recordingStartedAtRef = useRef(0)
  const discardRecordingOnStopRef = useRef(false)
  const sttAbortRef = useRef<AbortController | null>(null)
  const isTranscribingRef = useRef(false)
  const vadRecordingIdRef = useRef(0)
  const interimPollTimerRef = useRef<ReturnType<typeof setInterval> | null>(null)
  const isInterimInFlightRef = useRef(false)
  const interimAbortRef = useRef<AbortController | null>(null)
  const lastInterimChunkCountRef = useRef(0)
  const lastInterimResultChunkCountRef = useRef(0)
  const lastInterimTextRef = useRef('')

  const updateVoiceState = useCallback((next: VoiceState) => {
    voiceStateRef.current = next
    setVoiceState(next)
  }, [])

  const updateSttMode = useCallback((next: SttMode) => {
    sttModeRef.current = next
    setSttMode(next)
  }, [])

  const updateMicPermission = useCallback((next: MicPermissionState) => {
    micPermissionRef.current = next
    setMicPermissionState(next)
  }, [])

  const clearLiveTranscript = useCallback(() => {
    pendingAutoSendTextRef.current = ''
    lastInterimTextRef.current = ''
    setLiveTranscript('')
  }, [])

  /**
   * Detiene inmediatamente cualquier `<audio>` en reproducción, desbloquea la promesa
   * pendiente de la cola TTS y revoca todos los `ObjectURL` creados.
   */
  const cleanupAudioElement = useCallback(() => {
    // Paso 1: Desacoplar manejadores y pausar el elemento HTMLAudioElement activo
    const audio = currentAudioRef.current
    currentAudioRef.current = null
    if (audio) {
      audio.onended = null
      audio.onerror = null
      try {
        audio.pause()
      } catch {
        // Ignorar errores de pausa en navegadores restringidos
      }
      try {
        audio.currentTime = 0
      } catch {
        // Ignorar errores de reinicio de tiempo
      }
      audio.src = ''
    }
    // Paso 2: Resolver cualquier promesa bloqueada esperando el fin de reproducción
    if (playbackCancelResolveRef.current) {
      const resolve = playbackCancelResolveRef.current
      playbackCancelResolveRef.current = null
      resolve()
    }
    // Paso 3: Liberar URLs de Blob para prevenir fugas de memoria
    if (typeof URL !== 'undefined' && typeof URL.revokeObjectURL === 'function') {
      for (const u of createdUrlsRef.current) {
        try {
          URL.revokeObjectURL(u)
        } catch {
          // Ignorar errores al revocar ObjectURL
        }
      }
    }
    createdUrlsRef.current.clear()
  }, [])

  /**
   * Reproduce un `Blob` MP3 neuronal mediante `HTMLAudioElement` o recurre a `window.speechSynthesis`
   * si el Blob es nulo, vacío o falla la reproducción nativa.
   */
  const playBlobOrFallback = useCallback(
    async (sentence: string, blob: Blob | null, genId: number): Promise<void> => {
      // Paso 1: Verificar que la generación siga vigente antes de reproducir
      if (genId !== activeGenRef.current || !voiceModeEnabledRef.current) {
        return
      }

      // Paso 2: Ruta principal con Audio Blob neuronal descargado desde /api/tts/stream
      if (blob && blob.size > 0 && typeof Audio !== 'undefined') {
        let objectUrl: string | null = null
        try {
          if (typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
            objectUrl = URL.createObjectURL(blob)
            createdUrlsRef.current.add(objectUrl)
          }
          const audio = new Audio(objectUrl || undefined)
          currentAudioRef.current = audio

          await new Promise<void>((resolve) => {
            let settled = false
            const done = () => {
              if (settled) return
              settled = true
              playbackCancelResolveRef.current = null
              if (currentAudioRef.current === audio) {
                currentAudioRef.current = null
              }
              if (objectUrl && typeof URL !== 'undefined' && typeof URL.revokeObjectURL === 'function') {
                try {
                  URL.revokeObjectURL(objectUrl)
                } catch {
                  // Ignorar errores al revocar ObjectURL
                }
                createdUrlsRef.current.delete(objectUrl)
              }
              resolve()
            }

            playbackCancelResolveRef.current = done
            audio.onended = done
            audio.onerror = done

            const playRes = typeof audio.play === 'function' ? audio.play() : undefined
            if (playRes && typeof playRes.then === 'function') {
              playRes.catch(() => {
                done()
              })
            }
          })
          return
        } catch {
          // Continuar limpiamente hacia SpeechSynthesis si falla HTMLAudio
        }
      }

      // Paso 3: Respaldo local mediante Web SpeechSynthesis API si el backend TTS no produjo audio
      if (
        genId !== activeGenRef.current ||
        !voiceModeEnabledRef.current ||
        typeof window === 'undefined' ||
        !('speechSynthesis' in window)
      ) {
        return
      }

      await new Promise<void>((resolve) => {
        let settled = false
        const done = () => {
          if (settled) return
          settled = true
          playbackCancelResolveRef.current = null
          resolve()
        }
        playbackCancelResolveRef.current = done

        try {
          const UtteranceCtor = window.SpeechSynthesisUtterance
          if (typeof UtteranceCtor !== 'function') {
            done()
            return
          }
          const utter = new UtteranceCtor(sentence)
          const voice = selectSpanishSpeechVoice()
          if (voice) {
            utter.voice = voice
          }
          utter.lang = voice?.lang || 'es-EC'
          utter.rate = 1.04
          utter.onend = done
          utter.onerror = done
          window.speechSynthesis.speak(utter)
        } catch {
          done()
        }
      })
    },
    []
  )

  /**
   * Consumidor secuencial (single-worker) de la cola `playbackQueueRef`.
   * Garantiza orden estricto de oraciones y retorna el estado a `'listening'` al vaciarse.
   */
  const drainPlaybackQueue = useCallback(async () => {
    // Paso 1: Evitar múltiples consumidores simultáneos de la cola FIFO
    if (isDrainingRef.current) return
    isDrainingRef.current = true

    try {
      // Paso 2: Extraer cada oración, esperar su pre-descarga y reproducirla si no fue invalidada
      while (playbackQueueRef.current.length > 0) {
        const item = playbackQueueRef.current.shift()!
        if (item.genId !== activeGenRef.current || !voiceModeEnabledRef.current) {
          continue
        }

        updateVoiceState('speaking')
        const blob = await item.blobPromise
        if (item.genId !== activeGenRef.current || !voiceModeEnabledRef.current) {
          continue
        }

        await playBlobOrFallback(item.sentence, blob, item.genId)
      }
    } finally {
      // Paso 3: Liberar drenaje y regresar a 'listening' solo si el turno del LLM ya concluyó
      isDrainingRef.current = false
      if (
        playbackQueueRef.current.length === 0 &&
        voiceModeEnabledRef.current &&
        turnFinishedRef.current &&
        voiceStateRef.current === 'speaking'
      ) {
        updateVoiceState('listening')
      }
    }
  }, [playBlobOrFallback, updateVoiceState])

  /**
   * Inicia la descarga TTS asíncrona para una oración y la encola para reproducción secuencial.
   */
  const enqueueSentence = useCallback(
    (sentence: string, turnId: number, genId: number) => {
      // Paso 1: Descartar fragmentos si el modo voz se apagó, cambió el turno/generación o no es pronunciable
      if (!voiceModeEnabledRef.current) return
      if (turnId !== activeTurnIdRef.current || genId !== activeGenRef.current) return
      if (!isSpeakableFragment(sentence)) return

      // Paso 2: Crear AbortController dedicado y disparar fetch paralelo hacia /api/tts/stream
      const ctrl = new AbortController()
      pendingControllersRef.current.add(ctrl)

      const blobPromise = fetchSentenceAudioBlob(sentence, ctrl.signal, preferredVoice)
        .catch(() => null)
        .finally(() => {
          pendingControllersRef.current.delete(ctrl)
        })

      // Paso 3: Insertar en cola FIFO y despertar el consumidor secuencial
      playbackQueueRef.current.push({
        id: ++queueItemSeqRef.current,
        turnId,
        genId,
        sentence,
        blobPromise,
        abortController: ctrl,
      })

      void drainPlaybackQueue()
    },
    [drainPlaybackQueue, preferredVoice]
  )

  const clearSilenceTimer = useCallback(() => {
    if (silenceTimerRef.current !== null) {
      clearTimeout(silenceTimerRef.current)
      silenceTimerRef.current = null
    }
  }, [])

  /**
   * Ejecuta interrupción instantánea (**Barge-In**) de voz y generación en curso.
   *
   * Paso 1: Incrementa `activeGenRef` para invalidar cualquier callback/promesa previa.
   * Paso 2: Vacía búferes, limpia la cola FIFO y aborta todas las peticiones TTS en vuelo.
   * Paso 3: Detiene reproducción `<audio>` y `window.speechSynthesis`.
   * Paso 4: Aborta opcionalmente el stream SSE (`abortStream`) y actualiza `voiceState`.
   */
  const interruptSpeech = useCallback(
    (opts?: { abortStream?: boolean; nextState?: VoiceState }) => {
      // Paso 1: Invalidar generación activa y limpiar búferes/cola de reproducción
      activeGenRef.current += 1
      sentenceBufferRef.current = ''
      turnFinishedRef.current = true
      playbackQueueRef.current = []

      // Paso 2: Cancelar descargas TTS pendientes en red
      for (const ctrl of pendingControllersRef.current) {
        try {
          ctrl.abort()
        } catch {
          // Ignorar errores de abort
        }
      }
      pendingControllersRef.current.clear()

      // Paso 3: Detener elemento audio HTML y síntesis local del navegador
      cleanupAudioElement()

      if (typeof window !== 'undefined' && 'speechSynthesis' in window) {
        try {
          window.speechSynthesis.cancel()
        } catch {
          // Ignorar errores al cancelar speechSynthesis
        }
      }

      // Paso 4: Propagar cancelación hacia el stream SSE de chatService si se solicitó
      if (opts?.abortStream) {
        onInterruptStreamRef.current?.()
      }

      const fallbackState: VoiceState = voiceModeEnabledRef.current ? 'listening' : 'off'
      updateVoiceState(opts?.nextState ?? fallbackState)
    },
    [cleanupAudioElement, updateVoiceState]
  )

  /**
   * Marca el inicio de un nuevo turno de consulta al asistente incrementando `activeTurnIdRef`.
   */
  const markThinkingStart = useCallback((): number => {
    const nextTurn = ++activeTurnIdRef.current
    if (voiceModeEnabledRef.current) {
      turnFinishedRef.current = false
      sentenceBufferRef.current = ''
      updateVoiceState('thinking')
    }
    return nextTurn
  }, [updateVoiceState])

  /**
   * Alimenta el búfer de texto con cada delta recibido por SSE y despacha oraciones completas a TTS.
   * Usa umbral corto (20 caracteres) para la primera oración para minimizar la latencia al primer audio.
   */
  const feedStreamDelta = useCallback(
    (delta: string, turnId: number) => {
      if (!voiceModeEnabledRef.current) return
      if (turnId !== activeTurnIdRef.current) return
      if (!delta) return

      // Paso 1: Acumular delta en el búfer del turno actual
      sentenceBufferRef.current += delta
      const genId = activeGenRef.current

      // Paso 2: Extraer oraciones completas evitando micro-clips cortados (28 chars al inicio para baja latencia, 75 luego para entonación natural)
      while (true) {
        const minLen = playbackQueueRef.current.length === 0 && !isDrainingRef.current ? 28 : 75
        const extracted = extractNextSentence(sentenceBufferRef.current, minLen)
        if (!extracted) break
        sentenceBufferRef.current = extracted.rest
        enqueueSentence(extracted.sentence, turnId, genId)
      }
    },
    [enqueueSentence]
  )

  /**
   * Vacía el remanente final de texto del búfer cuando concluye el stream SSE.
   */
  const flushStreamSpeech = useCallback(
    (turnId: number) => {
      if (!voiceModeEnabledRef.current) return
      if (turnId !== activeTurnIdRef.current) return

      const remaining = sentenceBufferRef.current.trim()
      sentenceBufferRef.current = ''
      if (remaining) {
        enqueueSentence(remaining, turnId, activeGenRef.current)
      }
    },
    [enqueueSentence]
  )

  /**
   * Señala que el turno LLM terminó de emitir tokens; regresa a `'listening'` si no queda audio.
   */
  const markTurnFinished = useCallback(
    (turnId: number) => {
      if (turnId !== activeTurnIdRef.current) return
      turnFinishedRef.current = true
      if (
        voiceModeEnabledRef.current &&
        playbackQueueRef.current.length === 0 &&
        !isDrainingRef.current &&
        !currentAudioRef.current
      ) {
        updateVoiceState('listening')
      }
    },
    [updateVoiceState]
  )

  /**
   * Dispara Barge-In automático si el usuario comienza a teclear mientras el asistente piensa o habla.
   */
  const notifyUserTyping = useCallback(
    (nextValue: string) => {
      if (
        nextValue.trim().length > 0 &&
        (voiceStateRef.current === 'speaking' ||
          voiceStateRef.current === 'thinking' ||
          playbackQueueRef.current.length > 0 ||
          pendingControllersRef.current.size > 0 ||
          currentAudioRef.current !== null)
      ) {
        interruptSpeech({ abortStream: true })
      }
    },
    [interruptSpeech]
  )

  /**
   * Detiene el temporizador de transcripción intermedia y aborta cualquier petición STT previa en vuelo.
   */
  const clearInterimPoller = useCallback(() => {
    if (interimPollTimerRef.current !== null) {
      clearInterval(interimPollTimerRef.current)
      interimPollTimerRef.current = null
    }
    if (interimAbortRef.current) {
      interimAbortRef.current.abort()
      interimAbortRef.current = null
    }
    isInterimInFlightRef.current = false
  }, [])

  /**
   * Detiene la grabación `MediaRecorder` del canal VAD.
   * Si `discardAudio` es `true`, purga los chunks acumulados y omite la transcripción final.
   */
  const stopVadRecording = useCallback(
    (discardAudio: boolean) => {
      discardRecordingOnStopRef.current = discardAudio
      vadSpeechActiveMsRef.current = 0
      vadSilenceAfterSpeechMsRef.current = 0
      clearInterimPoller()
      const rec = mediaRecorderRef.current
      if (rec && rec.state === 'recording') {
        try {
          rec.stop()
        } catch {
          // Ignorar error si MediaRecorder ya había transicionado
        }
      }
      if (discardAudio) {
        setIsRecordingVad(false)
        recordedChunksRef.current = []
        lastInterimTextRef.current = ''
      }
    },
    [clearInterimPoller]
  )

  /**
   * Desmantela todo el grafo de Web Audio API (`AudioContext`, `AnalyserNode`, lazo VAD)
   * y aborta cualquier petición STT en curso, restableciendo los parámetros de calibración.
   */
  const stopWebAudioMonitor = useCallback(() => {
    if (vadTimerRef.current !== null) {
      clearInterval(vadTimerRef.current)
      vadTimerRef.current = null
    }
    stopVadRecording(true)
    if (sttAbortRef.current) {
      sttAbortRef.current.abort()
      sttAbortRef.current = null
    }
    isTranscribingRef.current = false
    setIsTranscribing(false)
    setMicLevel(0)
    calibrationElapsedMsRef.current = 0
    calibrationSamplesRef.current = []
    ambientFloorRef.current = 0.012
    analyserRef.current = null
    if (audioCtxRef.current) {
      const ctx = audioCtxRef.current
      audioCtxRef.current = null
      try {
        void ctx.close()
      } catch {
        // Ignorar error al cerrar AudioContext
      }
    }
  }, [stopVadRecording])

  /**
   * Detiene únicamente la instancia de Web Speech API (`SpeechRecognition`) sin cerrar el `MediaStream`.
   */
  const stopSpeechRecognitionOnly = useCallback(() => {
    clearSilenceTimer()
    if (restartTimerRef.current !== null) {
      clearTimeout(restartTimerRef.current)
      restartTimerRef.current = null
    }
    if (recognitionRef.current) {
      const rec = recognitionRef.current
      recognitionRef.current = null
      rec.onresult = null
      rec.onerror = null
      rec.onend = null
      try {
        rec.stop()
      } catch {
        try {
          rec.abort?.()
        } catch {
          // Ignorar errores al detener/abortar SpeechRecognition
        }
      }
    }
  }, [clearSilenceTimer])

  /**
   * Apaga por completo captura de micrófono, monitores Web Audio y reconocimiento Speech API,
   * liberando todas las pistas `MediaStreamTrack` del hardware.
   */
  const stopMicrophoneAndRecognition = useCallback(() => {
    clearSilenceTimer()
    pendingAutoSendTextRef.current = ''
    lastInterimTextRef.current = ''
    setLiveTranscript('')
    isMicPausedRef.current = false
    setIsMicPaused(false)
    isPushToTalkActiveRef.current = false
    setIsPushToTalkActive(false)
    stopSpeechRecognitionOnly()
    stopWebAudioMonitor()
    if (mediaStreamRef.current) {
      for (const track of mediaStreamRef.current.getTracks()) {
        try {
          track.stop()
        } catch {
          // Ignorar errores al detener pistas de audio
        }
      }
      mediaStreamRef.current = null
    }
  }, [clearSilenceTimer, stopSpeechRecognitionOnly, stopWebAudioMonitor])

  /**
   * Realiza la conmutación permanente de la sesión desde Web Speech API hacia `whisper-vad`
   * (usado en navegadores como Brave o cuando falla la nube de reconocimiento del navegador).
   */
  const switchToWhisperVad = useCallback(
    (reasonNotice?: string) => {
      speechApiBlockedRef.current = true
      stopSpeechRecognitionOnly()
      updateSttMode('whisper-vad')
      if (reasonNotice) {
        setVoiceNotice(reasonNotice)
      } else {
        setVoiceNotice(null)
      }
    },
    [stopSpeechRecognitionOnly, updateSttMode]
  )

  /**
   * Inicia una sesión de grabación VAD mediante `MediaRecorder` con sondeo intermedio *single-flight*.
   *
   * Flujo paso a paso:
   * - Paso 1: Verifica precondiciones (modo voz activo, stream válido, sin otra grabación ni STT final en vuelo).
   * - Paso 2: Inicializa `MediaRecorder` con `RECORDER_TIMESLICE_MS` (400ms) para acumular fragmentos `BlobPart`.
   * - Paso 3: Lanza el poller `INTERIM_POLL_MS` (750ms) con compuerta *single-flight* (`isInterimInFlightRef`):
   *   nunca apila dos peticiones Whisper concurrentes en CPU; envía `interim=true` y actualiza `liveTranscript`.
   * - Paso 4: En `onstop`, valida duración mínima (`>= 300ms`) y tamaño (`>= 128B`). Si no se grabaron
   *   nuevos chunks desde la última vista previa (`chunksCountAtStop <= cachedInterimChunkCount`),
   *   reutiliza `cachedInterimText` sin doble inferencia; caso contrario envía el audio completo (`interim=false`).
   */
  const beginVadRecording = useCallback(() => {
    // Paso 1: Guardia de estado para impedir grabaciones solapadas o durante transcripción final
    if (
      !voiceModeEnabledRef.current ||
      !mediaStreamRef.current ||
      typeof MediaRecorder === 'undefined' ||
      (mediaRecorderRef.current && mediaRecorderRef.current.state === 'recording') ||
      isTranscribingRef.current
    ) {
      return
    }

    // Paso 2: Reiniciar estado de chunks y generar ID único de sesión para prevenir carreras en interim
    clearInterimPoller()
    recordedChunksRef.current = []
    discardRecordingOnStopRef.current = false
    vadSilenceAfterSpeechMsRef.current = 0
    recordingStartedAtRef.current = Date.now()
    lastInterimChunkCountRef.current = 0
    lastInterimResultChunkCountRef.current = 0
    lastInterimTextRef.current = ''
    const recId = ++vadRecordingIdRef.current

    const mimeType = pickSupportedRecorderMime()
    let recorder: MediaRecorder
    try {
      recorder = mimeType
        ? new MediaRecorder(mediaStreamRef.current, { mimeType })
        : new MediaRecorder(mediaStreamRef.current)
    } catch {
      return
    }

    recorder.ondataavailable = (ev: BlobEvent) => {
      if (ev.data && ev.data.size > 0) {
        recordedChunksRef.current.push(ev.data)
      }
    }

    // Paso 4: Procesamiento al concluir la grabación del turno de habla
    recorder.onstop = async () => {
      clearInterimPoller()
      if (mediaRecorderRef.current === recorder) {
        mediaRecorderRef.current = null
      }
      setIsRecordingVad(false)

      const elapsedMs = Date.now() - recordingStartedAtRef.current
      const chunks = recordedChunksRef.current
      recordedChunksRef.current = []
      const chunksCountAtStop = chunks.length
      const cachedInterimText = lastInterimTextRef.current.trim()
      const cachedInterimChunkCount = lastInterimResultChunkCountRef.current

      // Paso 4.1: Descartar grabaciones canceladas, vacías o menores al umbral VAD_MIN_RECORDING_MS (300ms)
      if (
        discardRecordingOnStopRef.current ||
        !voiceModeEnabledRef.current ||
        chunksCountAtStop === 0 ||
        elapsedMs < VAD_MIN_RECORDING_MS
      ) {
        lastInterimTextRef.current = ''
        setLiveTranscript('')
        return
      }

      const blob = new Blob(chunks, { type: recorder.mimeType || 'audio/webm' })
      if (blob.size < 128) {
        lastInterimTextRef.current = ''
        setLiveTranscript('')
        return
      }

      // Paso 4.2: Optimización de latencia — reutilizar transcripción interim si no llegaron nuevos chunks
      if (cachedInterimText && chunksCountAtStop <= cachedInterimChunkCount) {
        lastInterimTextRef.current = ''
        setLiveTranscript('')
        if (isValidSpeechTurn(cachedInterimText)) {
          void onAutoSendRef.current(cachedInterimText)
        }
        return
      }

      // Paso 4.3: Inferencia final completa con Whisper (`interim = false`)
      const ctrl = new AbortController()
      sttAbortRef.current = ctrl
      isTranscribingRef.current = true
      setIsTranscribing(true)

      try {
        const res = await transcribeAudioBlob(blob, ctrl.signal, 'es', false)
        if (!voiceModeEnabledRef.current || ctrl.signal.aborted) return
        const spoken = res.text.trim()
        lastInterimTextRef.current = ''
        setLiveTranscript('')
        if (isValidSpeechTurn(spoken)) {
          void onAutoSendRef.current(spoken)
        }
      } catch (err) {
        lastInterimTextRef.current = ''
        setLiveTranscript('')
        if (!(err instanceof Error && err.name === 'AbortError')) {
          setVoiceNotice('No se pudo transcribir el audio en este momento.')
        }
      } finally {
        if (sttAbortRef.current === ctrl) {
          sttAbortRef.current = null
        }
        isTranscribingRef.current = false
        setIsTranscribing(false)
      }
    }

    mediaRecorderRef.current = recorder
    try {
      // Paso 3: Arrancar grabación fragmentada cada 400ms y poller intermedio single-flight cada 750ms
      recorder.start(RECORDER_TIMESLICE_MS)
      setIsRecordingVad(true)

      interimPollTimerRef.current = setInterval(() => {
        if (
          !voiceModeEnabledRef.current ||
          (isMicPausedRef.current && !isPushToTalkActiveRef.current) ||
          mediaRecorderRef.current !== recorder ||
          recorder.state !== 'recording'
        ) {
          return
        }
        // Compuerta single-flight: evita encolar peticiones Whisper superpuestas en CPU
        if (isInterimInFlightRef.current) {
          return
        }
        const currentChunks = recordedChunksRef.current
        if (currentChunks.length === 0 || currentChunks.length <= lastInterimChunkCountRef.current) {
          return
        }

        const chunkSnapshotCount = currentChunks.length
        const partialBlob = new Blob(currentChunks, { type: recorder.mimeType || 'audio/webm' })
        if (partialBlob.size < 128) return

        lastInterimChunkCountRef.current = chunkSnapshotCount
        isInterimInFlightRef.current = true
        const ctrl = new AbortController()
        interimAbortRef.current = ctrl

        void (async () => {
          try {
            const res = await transcribeAudioBlob(partialBlob, ctrl.signal, 'es', true)
            if (
              ctrl.signal.aborted ||
              !voiceModeEnabledRef.current ||
              vadRecordingIdRef.current !== recId
            ) {
              return
            }
            const preview = res.text.trim()
            if (preview) {
              lastInterimTextRef.current = preview
              lastInterimResultChunkCountRef.current = chunkSnapshotCount
              setLiveTranscript(preview)
            }
          } catch {
            // Ignorar errores o cancelaciones transitorias en vista previa intermedia
          } finally {
            if (interimAbortRef.current === ctrl) {
              interimAbortRef.current = null
            }
            isInterimInFlightRef.current = false
          }
        })()
      }, INTERIM_POLL_MS)
    } catch {
      clearInterimPoller()
      mediaRecorderRef.current = null
    }
  }, [clearInterimPoller])

  /**
   * Construye el pipeline DSP con Web Audio API y ejecuta el lazo VAD adaptativo cada 50ms.
   *
   * Flujo paso a paso:
   * - Paso 1: Conecta `MediaStreamAudioSourceNode` -> filtro `highpass` (`150 Hz`) ->
   *   filtro `lowpass` (`3600 Hz`) -> `AnalyserNode` (`fftSize = 512`), aislando la banda
   *   vocal humana y atenuando zumbidos eléctricos, ventiladores o ruido de oficina.
   * - Paso 2: Calcula el nivel de energía RMS en cada tick de `50ms` y normaliza `micLevel` (0..1).
   * - Paso 3: Calibra `ambientFloorRef` durante los primeros `600ms` (percentil 40 de muestras
   *   `rms < 0.25`) y luego adapta lentamente el piso ambiental en reposo (`0.96 / 0.04`).
   * - Paso 4: Calcula el umbral dinámico `max(0.028, ambientFloor * 2.4)`. Si en modo `speech-api`
   *   hay voz sostenida por `2500ms` sin ningún resultado, conmuta automáticamente a `whisper-vad`.
   * - Paso 5: En `whisper-vad`, exige `300ms` de voz sostenida para disparar Barge-In e iniciar
   *   `beginVadRecording()`, y cierra la grabación al detectar `1450ms` de silencio (o `2200ms`
   *   si la frase parcial termina en conector incompleto).
   */
  const startWebAudioMonitor = useCallback(
    (stream: MediaStream) => {
      stopWebAudioMonitor()

      const win =
        typeof window !== 'undefined'
          ? (window as unknown as {
              AudioContext?: typeof AudioContext
              webkitAudioContext?: typeof AudioContext
            })
          : undefined
      const AudioCtxCtor = win?.AudioContext || win?.webkitAudioContext
      if (typeof AudioCtxCtor !== 'function') {
        return
      }

      try {
        // Paso 1: Configurar grafo Web Audio con aislamiento de banda vocal (150 Hz - 3600 Hz)
        const ctx = new AudioCtxCtor()
        const source = ctx.createMediaStreamSource(stream)
        const analyser = ctx.createAnalyser()
        analyser.fftSize = 512
        analyser.smoothingTimeConstant = 0.4

        // Aislamiento de banda de voz (150 Hz - 3600 Hz) para atenuar zumbidos y ventiladores antes del AnalyserNode
        let monitorNode: AudioNode = source
        if (typeof ctx.createBiquadFilter === 'function') {
          const highpass = ctx.createBiquadFilter()
          highpass.type = 'highpass'
          highpass.frequency.value = 150

          const lowpass = ctx.createBiquadFilter()
          lowpass.type = 'lowpass'
          lowpass.frequency.value = 3600

          source.connect(highpass)
          highpass.connect(lowpass)
          monitorNode = lowpass
        }
        monitorNode.connect(analyser)

        audioCtxRef.current = ctx
        analyserRef.current = analyser
        const samples = new Uint8Array(analyser.fftSize)
        speechApiNoResultActiveAudioMsRef.current = 0
        calibrationElapsedMsRef.current = 0
        calibrationSamplesRef.current = []
        ambientFloorRef.current = 0.012

        // Paso 2: Lazo periódico VAD cada 50ms (VAD_TICK_MS)
        vadTimerRef.current = setInterval(() => {
          if (!voiceModeEnabledRef.current || !analyserRef.current) return
          if (isMicPausedRef.current && !isPushToTalkActiveRef.current) {
            vadSpeechActiveMsRef.current = 0
            setMicLevel(0)
            return
          }

          // Paso 2.1: Calcular energía RMS sobre dominio temporal centrado en 128
          analyserRef.current.getByteTimeDomainData(samples)
          let sumSq = 0
          for (let i = 0; i < samples.length; i++) {
            const norm = (samples[i] - 128) / 128
            sumSq += norm * norm
          }
          const rms = Math.sqrt(sumSq / samples.length)
          const level = Math.min(1, Number((rms * 3.2).toFixed(3)))
          setMicLevel(level)

          const isRecordingNow =
            Boolean(mediaRecorderRef.current) && mediaRecorderRef.current?.state === 'recording'

          // Paso 3: Calibración inicial de ruido ambiental (600ms, percentil 40) + seguimiento EMA lento en reposo
          if (calibrationElapsedMsRef.current < AMBIENT_CALIBRATION_MS) {
            calibrationElapsedMsRef.current += VAD_TICK_MS
            if (rms < 0.25) {
              calibrationSamplesRef.current.push(rms)
              const sorted = [...calibrationSamplesRef.current].sort((a, b) => a - b)
              const p40Idx = Math.max(0, Math.floor((sorted.length - 1) * 0.4))
              ambientFloorRef.current = Math.min(0.18, sorted[p40Idx] ?? rms)
            }
          } else if (
            !isRecordingNow &&
            rms < Math.max(MIN_SPEECH_RMS * 1.4, ambientFloorRef.current * 1.8)
          ) {
            ambientFloorRef.current = ambientFloorRef.current * 0.96 + rms * 0.04
          }

          // Paso 4: Calcular puerta de ruido dinámica y evaluar detección de voz (o PTT forzado)
          const dynamicSpeechThreshold = Math.max(
            MIN_SPEECH_RMS,
            ambientFloorRef.current * AMBIENT_MULTIPLIER
          )
          const isSpeechDetected =
            isPushToTalkActiveRef.current || rms >= dynamicSpeechThreshold

          // Paso 4.1: Auto-conmutación en entornos donde SpeechRecognition está silenciado (ej. Brave)
          if (sttModeRef.current === 'speech-api' && !speechApiGotResultRef.current) {
            if (isSpeechDetected) {
              speechApiNoResultActiveAudioMsRef.current += VAD_TICK_MS
              if (speechApiNoResultActiveAudioMsRef.current >= SILENT_SPEECH_API_FALLBACK_MS) {
                switchToWhisperVad()
                beginVadRecording()
              }
            }
            return
          }

          if (sttModeRef.current !== 'whisper-vad') {
            return
          }

          // Paso 5: Máquina VAD para disparo de Barge-In, inicio de grabación y cierre por silencio
          if (isSpeechDetected) {
            vadSpeechActiveMsRef.current += VAD_TICK_MS
            vadSilenceAfterSpeechMsRef.current = 0

            if (vadSpeechActiveMsRef.current >= VAD_SUSTAINED_VOICE_MS) {
              if (
                voiceStateRef.current === 'speaking' ||
                voiceStateRef.current === 'thinking' ||
                currentAudioRef.current !== null ||
                playbackQueueRef.current.length > 0
              ) {
                interruptSpeech({ abortStream: true, nextState: 'listening' })
              }
              if (!mediaRecorderRef.current || mediaRecorderRef.current.state === 'inactive') {
                beginVadRecording()
              }
            }
          } else {
            vadSpeechActiveMsRef.current = 0
            if (mediaRecorderRef.current && mediaRecorderRef.current.state === 'recording') {
              vadSilenceAfterSpeechMsRef.current += VAD_TICK_MS
              const requiredSilenceMs = endsWithIncompleteConnector(lastInterimTextRef.current)
                ? BASE_SILENCE_AUTO_SEND_MS + DANGLING_CONNECTOR_GRACE_MS
                : BASE_SILENCE_AUTO_SEND_MS
              if (vadSilenceAfterSpeechMsRef.current >= requiredSilenceMs) {
                stopVadRecording(false)
              }
            }
          }
        }, VAD_TICK_MS)
      } catch {
        // Ignorar restricciones de AudioContext en pruebas headless o mocks
      }
    },
    [beginVadRecording, interruptSpeech, stopVadRecording, stopWebAudioMonitor, switchToWhisperVad]
  )

  /**
   * Inicializa el motor primario Web Speech API (`es-EC` con respaldo `es-ES`).
   *
   * Paso 1: Si no hay soporte o el navegador bloqueó el servicio, pasa directamente a `whisper-vad`.
   * Paso 2: En `onresult`, concatena solo los resultados posteriores a `consumedResultsRef`, dispara
   * Barge-In si el fragmento supera el filtro `isMeaningfulUserInterrupt`, actualiza `liveTranscript`
   * y programa el auto-envío tras el silencio adaptativo (`1450ms` / `2200ms`).
   * Paso 3: En `onerror`, conmuta automáticamente a `whisper-vad` ante errores de red/servicio/captura.
   * Paso 4: En `onend`, reinicia el reconocimiento tras `150ms` si la sesión sigue en modo escucha continua.
   */
  const startSpeechRecognition = useCallback(() => {
    if (isMicPausedRef.current && !isPushToTalkActiveRef.current) {
      return
    }
    // Paso 1: Verificar disponibilidad del constructor nativo y ausencia de bloqueo previo
    const RecognitionCtor = getSpeechRecognitionCtor()
    if (!RecognitionCtor || speechApiBlockedRef.current) {
      updateSttMode('whisper-vad')
      return
    }

    if (recognitionRef.current) return

    const rec = new RecognitionCtor()
    rec.continuous = true
    rec.interimResults = true
    rec.maxAlternatives = 1
    rec.lang = recogLangRef.current
    consumedResultsRef.current = 0
    speechApiGotResultRef.current = false
    updateSttMode('speech-api')

    // Paso 2: Procesamiento incremental de transcripciones parciales/finales y temporizador de silencio
    rec.onresult = (event: SpeechRecognitionEventLike) => {
      if (!voiceModeEnabledRef.current || (isMicPausedRef.current && !isPushToTalkActiveRef.current)) {
        return
      }
      speechApiGotResultRef.current = true
      speechApiNoResultActiveAudioMsRef.current = 0

      const results = event.results
      if (!results || results.length === 0) return

      if (results.length < consumedResultsRef.current) {
        consumedResultsRef.current = 0
      }

      const startIdx = consumedResultsRef.current
      let combined = ''
      let hasFinal = false

      for (let i = startIdx; i < results.length; i++) {
        const res = results[i]
        const text = res?.[0]?.transcript || ''
        if (text) {
          combined = combined ? `${combined.trim()} ${text.trim()}` : text.trim()
        }
        if (res?.isFinal) {
          hasFinal = true
        }
      }

      const cleanPhrase = combined.trim()
      if (!cleanPhrase) return

      // Paso 2.1: Disparar Barge-In únicamente ante habla humana significativa (no ruido puntual)
      if (
        (voiceStateRef.current === 'speaking' ||
          voiceStateRef.current === 'thinking' ||
          currentAudioRef.current !== null ||
          playbackQueueRef.current.length > 0) &&
        isMeaningfulUserInterrupt(cleanPhrase, hasFinal)
      ) {
        interruptSpeech({ abortStream: true, nextState: 'listening' })
      }

      pendingAutoSendTextRef.current = cleanPhrase
      setLiveTranscript(cleanPhrase)

      // Paso 2.2: Reiniciar reloj de silencio adaptativo (2200ms si termina en conector abierto)
      clearSilenceTimer()
      const silenceWaitMs = endsWithIncompleteConnector(cleanPhrase)
        ? BASE_SILENCE_AUTO_SEND_MS + DANGLING_CONNECTOR_GRACE_MS
        : BASE_SILENCE_AUTO_SEND_MS

      silenceTimerRef.current = setTimeout(() => {
        const toSend = pendingAutoSendTextRef.current.trim()
        pendingAutoSendTextRef.current = ''
        setLiveTranscript('')
        consumedResultsRef.current = results.length
        if (
          voiceModeEnabledRef.current &&
          (!isMicPausedRef.current || isPushToTalkActiveRef.current) &&
          isValidSpeechTurn(toSend)
        ) {
          void onAutoSendRef.current(toSend)
        }
      }, silenceWaitMs)
    }

    // Paso 3: Manejo resiliente de fallos de idioma, red o permisos de micrófono
    rec.onerror = (err: SpeechRecognitionErrorEventLike) => {
      if (err.error === 'language-not-supported' && recogLangRef.current !== 'es-ES') {
        recogLangRef.current = 'es-ES'
        return
      }
      if (err.error === 'network' || err.error === 'service-not-allowed' || err.error === 'audio-capture') {
        switchToWhisperVad()
        return
      }
      if (err.error === 'not-allowed') {
        updateMicPermission('denied')
        setVoiceNotice('Permiso de micrófono denegado · escribe para conversar y escuchar al asistente.')
        stopMicrophoneAndRecognition()
      }
    }

    // Paso 4: Auto-reanudación continua cada 150ms cuando el navegador cierra una ráfaga
    rec.onend = () => {
      recognitionRef.current = null
      if (
        voiceModeEnabledRef.current &&
        !isMicPausedRef.current &&
        micPermissionRef.current === 'granted' &&
        sttModeRef.current === 'speech-api' &&
        !speechApiBlockedRef.current
      ) {
        restartTimerRef.current = setTimeout(() => {
          restartTimerRef.current = null
          if (
            voiceModeEnabledRef.current &&
            !isMicPausedRef.current &&
            micPermissionRef.current === 'granted' &&
            sttModeRef.current === 'speech-api'
          ) {
            startSpeechRecognitionRef.current()
          }
        }, 150)
      }
    }

    recognitionRef.current = rec
    try {
      rec.start()
    } catch {
      recognitionRef.current = null
      switchToWhisperVad()
    }
  }, [clearSilenceTimer, interruptSpeech, stopMicrophoneAndRecognition, switchToWhisperVad, updateMicPermission, updateSttMode])

  useEffect(() => {
    startSpeechRecognitionRef.current = startSpeechRecognition
  }, [startSpeechRecognition])

  /**
   * Pausa o reanuda la captura del micrófono manteniendo activo el canal de salida TTS.
   */
  const toggleMicPause = useCallback(() => {
    if (!voiceModeEnabledRef.current) return
    const nextPaused = !isMicPausedRef.current
    isMicPausedRef.current = nextPaused
    setIsMicPaused(nextPaused)

    if (nextPaused) {
      // Paso 1: Silenciar medidor y descartar capturas/transcripciones activas al pausar
      setMicLevel(0)
      vadSpeechActiveMsRef.current = 0
      pendingAutoSendTextRef.current = ''
      setLiveTranscript('')
      stopSpeechRecognitionOnly()
      stopVadRecording(true)
      if (sttAbortRef.current) {
        sttAbortRef.current.abort()
        sttAbortRef.current = null
      }
    } else if (
      // Paso 2: Reactivar SpeechRecognition si es el motor activo al despausar
      sttModeRef.current === 'speech-api' &&
      micPermissionRef.current === 'granted' &&
      !speechApiBlockedRef.current
    ) {
      startSpeechRecognitionRef.current()
    }
  }, [stopSpeechRecognitionOnly, stopVadRecording])

  /**
   * Activa la captura manual **Push-to-Talk (PTT)** recordando el estado previo de pausa
   * e interrumpiendo de inmediato cualquier locución del asistente (Barge-In manual).
   */
  const startPushToTalk = useCallback(() => {
    if (!voiceModeEnabledRef.current) return
    // Paso 1: Preservar estado previo de pausa y habilitar captura forzada
    pttPrePauseStateRef.current = isMicPausedRef.current
    isPushToTalkActiveRef.current = true
    setIsPushToTalkActive(true)
    if (isMicPausedRef.current) {
      isMicPausedRef.current = false
      setIsMicPaused(false)
    }
    // Paso 2: Ejecutar Barge-In si el asistente está hablando o generando respuesta
    if (
      voiceStateRef.current === 'speaking' ||
      voiceStateRef.current === 'thinking' ||
      currentAudioRef.current !== null ||
      playbackQueueRef.current.length > 0
    ) {
      interruptSpeech({ abortStream: true, nextState: 'listening' })
    }
    // Paso 3: Iniciar captura en el motor STT correspondiente
    if (sttModeRef.current === 'speech-api' && micPermissionRef.current === 'granted' && !speechApiBlockedRef.current) {
      startSpeechRecognitionRef.current()
    } else if (sttModeRef.current === 'whisper-vad') {
      beginVadRecording()
    }
  }, [beginVadRecording, interruptSpeech])

  /**
   * Finaliza la captura **Push-to-Talk (PTT)**, dispara el envío inmediato de la transcripción
   * y restaura la pausa del micrófono si estaba silenciado antes de pulsar.
   */
  const endPushToTalk = useCallback(() => {
    if (!isPushToTalkActiveRef.current) return
    isPushToTalkActiveRef.current = false
    setIsPushToTalkActive(false)

    // Paso 1: Finalizar captura VAD o enviar inmediatamente el búfer acumulado de SpeechRecognition
    if (sttModeRef.current === 'whisper-vad' && mediaRecorderRef.current?.state === 'recording') {
      stopVadRecording(false)
    } else if (sttModeRef.current === 'speech-api') {
      clearSilenceTimer()
      const toSend = pendingAutoSendTextRef.current.trim()
      pendingAutoSendTextRef.current = ''
      setLiveTranscript('')
      if (voiceModeEnabledRef.current && isValidSpeechTurn(toSend)) {
        void onAutoSendRef.current(toSend)
      }
    }

    // Paso 2: Restaurar silencio previo si el usuario mantenía el micrófono en pausa
    if (pttPrePauseStateRef.current) {
      isMicPausedRef.current = true
      setIsMicPaused(true)
      setMicLevel(0)
      stopSpeechRecognitionOnly()
    }
  }, [clearSilenceTimer, stopSpeechRecognitionOnly, stopVadRecording])

  /**
   * Apaga completamente el modo de voz, liberando hardware de micrófono y cancelando stream/audio.
   */
  const turnOffVoiceMode = useCallback(() => {
    voiceModeEnabledRef.current = false
    setVoiceModeEnabledState(false)
    setVoiceNotice(null)
    stopMicrophoneAndRecognition()
    interruptSpeech({ abortStream: true, nextState: 'off' })
  }, [interruptSpeech, stopMicrophoneAndRecognition])

  /**
   * Alterna la activación del modo de voz completo.
   *
   * Paso 1: Si estaba activo, delega en `turnOffVoiceMode()`.
   * Paso 2: Reinicia estados y generación sin reproducir mensajes antiguos del historial.
   * Paso 3: Solicita permiso de micrófono con `echoCancellation`, `noiseSuppression` y
   * `autoGainControl` habilitados y arranca el monitor Web Audio.
   * Paso 4: Inicia Web Speech API o `whisper-vad` según soporte del navegador.
   */
  const toggleVoiceMode = useCallback(async () => {
    if (voiceModeEnabledRef.current) {
      turnOffVoiceMode()
      return
    }

    // Paso 1: Nunca reproducir historial previo al encender el modo voz
    voiceModeEnabledRef.current = true
    setVoiceModeEnabledState(true)
    isMicPausedRef.current = false
    setIsMicPaused(false)
    isPushToTalkActiveRef.current = false
    setIsPushToTalkActive(false)
    setVoiceNotice(null)
    speechApiBlockedRef.current = false
    activeGenRef.current += 1
    sentenceBufferRef.current = ''
    turnFinishedRef.current = true
    updateVoiceState('listening')

    // Paso 2: Evaluar capacidades del navegador (SpeechRecognition y MediaDevices)
    const RecognitionCtor = getSpeechRecognitionCtor()
    const hasMedia =
      typeof navigator !== 'undefined' &&
      Boolean(navigator.mediaDevices) &&
      typeof navigator.mediaDevices.getUserMedia === 'function'

    if (!RecognitionCtor && !hasMedia) {
      updateMicPermission('unsupported')
      setVoiceNotice('Micrófono no disponible en este navegador · el asistente responderá con voz.')
      return
    }

    // Paso 3: Capturar MediaStream con cancelación de eco y supresión de ruido para habilitar Full-Duplex
    if (hasMedia) {
      try {
        const stream = await navigator.mediaDevices.getUserMedia({
          audio: {
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl: true,
          },
        })
        if (!voiceModeEnabledRef.current) {
          for (const track of stream.getTracks()) track.stop()
          return
        }
        mediaStreamRef.current = stream
        updateMicPermission('granted')
        startWebAudioMonitor(stream)
      } catch (err) {
        const isNotAllowed =
          err instanceof Error && (err.name === 'NotAllowedError' || err.name === 'PermissionDeniedError')
        updateMicPermission(isNotAllowed ? 'denied' : 'unsupported')
        setVoiceNotice(
          isNotAllowed
            ? 'Micrófono bloqueado · puedes escribir y el asistente seguirá respondiendo con voz.'
            : 'No se detectó micrófono activo · la voz de salida sigue disponible.'
        )
        return
      }
    } else {
      updateMicPermission('granted')
    }

    // Paso 4: Arrancar motor STT inicial (SpeechRecognition con fallback a whisper-vad)
    if (voiceModeEnabledRef.current) {
      if (RecognitionCtor) {
        startSpeechRecognition()
      } else {
        updateSttMode('whisper-vad')
      }
    }
  }, [startSpeechRecognition, startWebAudioMonitor, turnOffVoiceMode, updateMicPermission, updateSttMode, updateVoiceState])

  // Limpieza garantizada al desmontar el componente consumidor del hook
  useEffect(() => {
    return () => {
      voiceModeEnabledRef.current = false
      stopMicrophoneAndRecognition()
      interruptSpeech({ abortStream: true, nextState: 'off' })
    }
  }, [interruptSpeech, stopMicrophoneAndRecognition])

  return {
    voiceModeEnabled,
    voiceState,
    sttMode,
    liveTranscript,
    clearLiveTranscript,
    micPermissionState,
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
  }
}

export default useVoiceAssistant
