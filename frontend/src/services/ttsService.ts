import { generateCorrelationId } from './api'

/** URL base del servicio TTS/MCP (vacía en Nginx/Docker; URL pública de Render en Vercel). */
const MCP_BASE_URL = (import.meta.env.VITE_MCP_BASE_URL || '').replace(/\/$/, '')

/** Construye cabeceras JSON/audio con JWT y `X-Correlation-Id` para streaming TTS. */
function buildTtsHeaders(): Record<string, string> {
  const token = localStorage.getItem('coffee_access_token')
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'audio/mpeg',
    'X-Correlation-Id': generateCorrelationId(),
  }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }
  return headers
}

/** Abre el flujo HTTP POST hacia `/api/tts/stream` enviando texto limpio y voz opcional. */
async function openTtsResponse(
  url: string,
  text: string,
  signal?: AbortSignal,
  voice?: string
): Promise<Response> {
  const payload: Record<string, string> = { text }
  if (voice) {
    payload.voice = voice
  }
  const response = await fetch(url, {
    method: 'POST',
    headers: buildTtsHeaders(),
    body: JSON.stringify(payload),
    signal,
  })
  if (!response.ok) {
    throw new Error(`TTS HTTP ${response.status}`)
  }
  return response
}

/**
 * Descarga en streaming chunks MP3 de `edge-tts` desde `/api/tts/stream` (con fallback localhost:8000)
 * y ensambla el Blob `audio/mpeg` listo para reproducción con soporte de cancelación (`AbortSignal`).
 */
export async function fetchSentenceAudioBlob(
  text: string,
  signal?: AbortSignal,
  voice?: string
): Promise<Blob> {
  let response: Response
  try {
    response = await openTtsResponse(`${MCP_BASE_URL}/api/tts/stream`, text, signal, voice)
  } catch (firstErr) {
    if (firstErr instanceof Error && firstErr.name === 'AbortError') {
      throw firstErr
    }
    if (firstErr instanceof Error && firstErr.message.startsWith('TTS HTTP ')) {
      throw firstErr
    }
    response = await openTtsResponse('http://localhost:8000/api/tts/stream', text, signal, voice)
  }

  if (response.body && typeof response.body.getReader === 'function') {
    const reader = response.body.getReader()
    const chunks: BlobPart[] = []
    try {
      while (true) {
        if (signal?.aborted) {
          throw new DOMException('Aborted', 'AbortError')
        }
        const { done, value } = await reader.read()
        if (done) break
        if (value && value.byteLength > 0) {
          chunks.push(new Uint8Array(value))
        }
      }
    } finally {
      try {
        reader.releaseLock()
      } catch {
        // Ignore already-released reader locks
      }
    }
    return new Blob(chunks, { type: 'audio/mpeg' })
  }

  return await response.blob()
}

/**
 * Selecciona la mejor voz en español disponible en `window.speechSynthesis` como fallback local,
 * priorizando voces neuronales/Microsoft/Google y acentos regionales (`es-EC`, `es-MX`, `es-CO`).
 */
export function selectSpanishSpeechVoice(): SpeechSynthesisVoice | null {
  if (typeof window === 'undefined' || !('speechSynthesis' in window)) {
    return null
  }
  const voices = window.speechSynthesis.getVoices?.() || []
  const spanish = voices.filter((v) => v.lang?.toLowerCase().startsWith('es'))
  if (spanish.length === 0) return null

  const preferredOrder = ['es-ec', 'es-mx', 'es-co', 'es-es', 'es-us']
  const neuralHint = (name: string) => /google|natural|neural|online|microsoft/i.test(name)

  const sorted = [...spanish].sort((a, b) => {
    const aNeural = neuralHint(a.name) ? 1 : 0
    const bNeural = neuralHint(b.name) ? 1 : 0
    if (aNeural !== bNeural) return bNeural - aNeural
    const aIdx = preferredOrder.findIndex((p) => a.lang.toLowerCase().startsWith(p))
    const bIdx = preferredOrder.findIndex((p) => b.lang.toLowerCase().startsWith(p))
    return (aIdx === -1 ? 99 : aIdx) - (bIdx === -1 ? 99 : bIdx)
  })
  return sorted[0] || null
}

/** Fachada exportada de servicios Text-to-Speech (streaming neural y fallback del navegador). */
export const ttsService = {
  fetchSentenceAudioBlob,
  selectSpanishSpeechVoice,
}

export default ttsService
