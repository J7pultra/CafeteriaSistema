import { generateCorrelationId } from './api'

/** URL base del servicio STT/MCP (vacía en Nginx/Docker; URL pública de Render en Vercel). */
const MCP_BASE_URL = (import.meta.env.VITE_MCP_BASE_URL || '').replace(/\/$/, '')

/** Resultado estructurado devuelto por `/api/stt/transcribe` (Whisper CPU int8). */
export interface SttTranscribeResult {
  text: string
  duration_ms: number
  interim?: boolean
  traceId?: string
}

/** Construye cabeceras de autenticación JWT y correlación para peticiones multipart STT. */
function buildSttHeaders(): Record<string, string> {
  const token = localStorage.getItem('coffee_access_token')
  const headers: Record<string, string> = {
    'X-Correlation-Id': generateCorrelationId(),
  }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }
  return headers
}

/** Envía el FormData con audio grabado al endpoint destino validando errores HTTP. */
async function postSttForm(
  url: string,
  formData: FormData,
  signal?: AbortSignal
): Promise<Response> {
  const response = await fetch(url, {
    method: 'POST',
    headers: buildSttHeaders(),
    body: formData,
    signal,
  })
  if (!response.ok) {
    throw new Error(`STT HTTP ${response.status}`)
  }
  return response
}

/**
 * Transcribe un Blob de audio (WebM/OGG/WAV) usando el servicio local Whisper.
 * Soporta `interim=true` para previsualización ultrarrápida palabra a palabra en navegadores sin Web Speech API.
 */
export async function transcribeAudioBlob(
  blob: Blob,
  signal?: AbortSignal,
  language = 'es',
  interim = false
): Promise<SttTranscribeResult> {
  const form = new FormData()
  const ext = blob.type.includes('ogg')
    ? 'ogg'
    : blob.type.includes('wav')
    ? 'wav'
    : 'webm'
  form.append('file', blob, `voice-input.${ext}`)
  form.append('language', language)
  form.append('interim', interim ? 'true' : 'false')

  const suffix = interim ? '?interim=true' : ''
  let response: Response
  try {
    response = await postSttForm(`${MCP_BASE_URL}/api/stt/transcribe${suffix}`, form, signal)
  } catch (firstErr) {
    if (firstErr instanceof Error && firstErr.name === 'AbortError') {
      throw firstErr
    }
    if (firstErr instanceof Error && firstErr.message.startsWith('STT HTTP ')) {
      throw firstErr
    }
    response = await postSttForm(`http://localhost:8000/api/stt/transcribe${suffix}`, form, signal)
  }

  const data = (await response.json()) as SttTranscribeResult
  return {
    text: String(data?.text || '').trim(),
    duration_ms: Number(data?.duration_ms || 0),
    interim: typeof data?.interim === 'boolean' ? data.interim : interim,
    traceId: data?.traceId,
  }
}

export const sttService = {
  transcribeAudioBlob,
}

export default sttService
