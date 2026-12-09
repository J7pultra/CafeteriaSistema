# Reporte de Tareas Completadas — Modo Voz Conversacional Humano (Sistema Café Enterprise)

> **Documento orientado a revisión técnica y reporte de entregables (Supervisión de TI)**  
> **Alcance:** `cliente_service_mcp` (Starlette/Uvicorn + Edge-TTS + `faster-whisper`) · `frontend` (React 19 + TypeScript + Web Audio API + Nginx) · `docker-compose.yml`  
> **Modelo LLM preservado:** `gemini-3.5-flash-lite` (variable `GEMINI_MODEL`, **sin downgrade** y **sin APIs de pago adicionales**)

---

## 1. Resumen Ejecutivo del Entregable

Se implementó, estabilizó y blindó de extremo a extremo el **Modo Voz Conversacional Humano** para el asistente IA de **Sistema Café Enterprise**. El objetivo alcanzado permite mantener conversaciones naturales de manos libres en español con síntesis de voz neuronal en streaming, interrupción instantánea por voz o escritura (*barge-in*), compatibilidad multi-navegador sin bloqueo (Chrome, Edge, Brave y Firefox) y operación estable en oficinas con ruido de fondo, manteniendo **costo cero** en APIs externas adicionales y preservando las garantías de seguridad Zero-Trust (JWT HS256, RBAC/PBAC, Anti-IDOR, `PromptShield`, `RateLimiter`, DLP) y el SLA de baja latencia (`< 1 s`).

---

## 2. Desglose de Tareas Específicas Realizadas

| # | Tarea / Entregable | Estado | Detalle Técnico Implementado | Archivos Impactados |
| :-: | :--- | :---: | :--- | :--- |
| **1** | **Síntesis de voz neuronal en streaming (`edge-tts` + Redis DB 3)** | `Completado` | Implementación de servicio TTS asíncrono gratuito (`es-EC-AndreaNeural`), sanitizador de texto hablado `clean_text_for_speech` (elimina Markdown, emojis, tablas y URLs; normaliza `$2.50 USD` -> `"2 dólares con 50 centavos"`, `SKU` -> `"código"`, `%` -> `"por ciento"`), caché binaria MP3 en **Redis DB 3** (límite `<= 250 KB/entrada`, TTL `600 s`, prefijo `coffee:tts:`) con fallback LRU local (`_local_lru`), endpoint protegido `POST /api/tts/stream` (JWT, `RateLimiter`, `X-Correlation-Id`, `X-TTS-Cache`) y proxy sin buffering (`proxy_buffering off`, `gzip off`). | `cliente_service_mcp/requirements.txt`, `cliente_service_mcp/mcp_service/client/tts_service.py`, `cliente_service_mcp/mcp_service/client/client_app.py`, `cliente_service_mcp/mcp_service/config.py`, `frontend/nginx.conf`, `frontend/vite.config.ts` |
| **2** | **Adaptación conversacional del orquestador (`voice_mode`)** | `Completado` | Propagación del booleano `voice_mode` desde React (`chatService.ts`) hacia `POST /api/chat` y `POST /api/chat/stream`. En `context_router.py` (`build_gemini_prompt_parts`), la instrucción de tono conversacional hablado (2–4 oraciones sin Markdown ni tablas) se inyecta en el **sufijo dinámico**, manteniendo 100% determinista el prefijo estático por rol/dominio para *Implicit Context Caching* en Gemini. En Redis DB 2 (`semantic_cache.py`), las claves exactas y buckets incluyen el tag `voice` vs `text` para evitar mezclar respuestas habladas y escritas. | `cliente_service_mcp/mcp_service/client/client_app.py`, `cliente_service_mcp/mcp_service/client/chatbot_agent.py`, `cliente_service_mcp/mcp_service/client/context_router.py`, `cliente_service_mcp/mcp_service/memory/semantic_cache.py`, `frontend/src/services/chatService.ts` |
| **3** | **Reconocimiento de voz híbrido multi-navegador (`faster-whisper` local)** | `Completado` | Implementación de `stt_service.py` (`LocalSTTService`, modelo `WhisperModel("base", device="cpu", compute_type="int8")`) con carga singleton perezosa, precarga en segundo plano sin bloquear el arranque y persistencia de pesos en volumen Docker (`whisper_cache:/app/.cache/whisper`). Endpoint seguro `POST /api/stt/transcribe` (JWT Zero-Trust, `RateLimiter`, multipart y binario hasta `10 MB`, proxy `client_max_body_size 10m` en Nginx). Resolución de incompatibilidad de `faster-whisper` con PyAV 19 (`av>=12.0.0,<16.0.0` + decodificador compatible `_decode_audio_compatible`) y ajuste de recursos del contenedor `mcp-client` (`1024M` RAM / `1.50` vCPU). En `useVoiceAssistant.ts` y `sttService.ts`, detección automática de entornos con `SpeechRecognition` ausente o bloqueado (`network` / `service-not-allowed` / `audio-capture` o `> 2.5 s` de audio real sin `onresult` en Brave) con conmutación transparente a VAD + `MediaRecorder`. | `cliente_service_mcp/requirements.txt`, `cliente_service_mcp/Dockerfile`, `cliente_service_mcp/mcp_service/client/stt_service.py`, `cliente_service_mcp/mcp_service/client/client_app.py`, `docker-compose.yml`, `frontend/nginx.conf`, `frontend/vite.config.ts`, `frontend/src/services/sttService.ts`, `frontend/src/hooks/useVoiceAssistant.ts` |
| **4** | **Transcripción progresiva en vivo y filtrado anti-ruido de oficina** | `Completado` | Aceleración de inferencia Whisper (`beam_size=1`, `best_of=1`, `without_timestamps=True`, `condition_on_previous_text=False`, `temperature=0.0`) y soporte `?interim=true` en `/api/stt/transcribe`. En frontend, captura continua con `mediaRecorder.start(400)` y sondeo `interim=true` cada `750 ms` con **single-flight gating** para pintar palabras reales en vivo dentro del input sin saturar CPU. Cadena Web Audio API (`BiquadFilterNode` pasa-altos `150 Hz` + pasa-bajos `3600 Hz`) previa al `AnalyserNode`, calibración adaptativa de piso ambiente `ambientNoiseFloor` (`600 ms` iniciales + seguimiento en silencio) y umbral `max(0.028, ambientNoiseFloor * 2.4)` sostenido `>= 300 ms`. En backend (`filter_stt_text` / `collect_filtered_segments`) y frontend (`isValidSpeechTurn`), filtrado por `no_speech_prob > 0.60`, `avg_logprob < -0.85`, VAD estricto (`threshold=0.65`), eliminación de bucles repetitivos, alucinaciones de silencio (`"amara.org"`, `"subtítulos"`, `"gracias por ver"`) y descarte silencioso de fragmentos `< 3` caracteres o stopwords sueltas (`"es"`, `"eh"`, `"mm"`, `"el"`, `"la"`, `"de"`, `"un"`, etc.). | `cliente_service_mcp/mcp_service/client/stt_service.py`, `cliente_service_mcp/mcp_service/client/client_app.py`, `frontend/src/services/sttService.ts`, `frontend/src/hooks/useVoiceAssistant.ts` |
| **5** | **Motor de Barge-In, pausas inteligentes y corrección de bloqueos en `"Consultando sistema..."`** | `Completado` | Eliminación de condición de carrera entre `onInterruptStream` y `finally` mediante contador monotónico `activeRequestIdRef` en `FloatingChatWidget.tsx` y `ChatPage.tsx` (limpieza inmediata de `loading` y burbujas vacías ante `AbortError` o Barge-In). Incorporación de watchdogs SSE de inactividad (`15 s`) y límite máximo (`25 s`) en `chatService.ts`, `gemini_service.py` y `chatbot_agent.py` garantizando siempre la emisión de `token` y `done`. Ruta rápida en `fast_path.py` (`clarify_incomplete_query`) para responder al instante sin colgar ni cachear frases dictadas incompletas (ej. `"Quiero que me digas el precio de"`). Pausa inteligente de auto-envío: `1450 ms` base ampliados a `2200 ms` (`+750 ms`) cuando termina en conector español colgante (`de`, `del`, `el`, `la`, `para`, `que`, etc.). | `frontend/src/components/common/FloatingChatWidget.tsx`, `frontend/src/pages/ChatPage.tsx`, `frontend/src/services/chatService.ts`, `frontend/src/hooks/useVoiceAssistant.ts`, `cliente_service_mcp/mcp_service/client/gemini_service.py`, `cliente_service_mcp/mcp_service/client/chatbot_agent.py`, `cliente_service_mcp/mcp_service/client/client_app.py`, `cliente_service_mcp/mcp_service/client/fast_path.py` |
| **6** | **Integración UX en interfaz y permisos de navegador** | `Completado` | Botón de activación de Modo Voz ubicado inmediatamente a la izquierda del botón de reinicio en encabezados sin leer historial previo al activarse. Eliminación completa del banner superior (`floating-voice-status` / `chatpage-voice-status`) y unificación en el componente `VoiceChatInputBar.tsx`: dictado directo en el `<input>` inferior (sin texto `"Transcribiendo..."`), borde/resplandor café claro reactivo al nivel del micrófono (`micLevel`), barras de onda a la izquierda, placeholder discreto `"Habla ahora..."`, botón `Enviar` oculto durante escucha activa (reaparece al escribir manualmente), botón compacto `Detener` durante locución y botón derecho de micrófono para pausar/reanudar escucha o Push-to-Talk sin apagar la voz de salida. Ajuste `maxHeight: calc(100vh - 2rem)` + `minHeight: 0` para evitar recortes en pantalla y encabezado `Permissions-Policy: microphone=(self)` en Nginx. | `frontend/src/components/common/VoiceChatInputBar.tsx`, `frontend/src/components/common/FloatingChatWidget.tsx`, `frontend/src/pages/ChatPage.tsx`, `frontend/src/index.css`, `frontend/nginx.conf` |
| **7** | **Validación automatizada y verificación en vivo sobre Docker** | `Completado` | Cobertura completa de sanitización de voz, caché DB 3, aislamiento de claves DB 2, endpoint `POST /api/stt/transcribe` (auth JWT, validación vacía, `?interim=true`, parámetros de baja latencia y filtros anti-alucinación), manejo de consultas truncadas/timeouts SSE, UX del input integrado, pausa de micrófono, single-flight gating `interim`, fallback Brave VAD y descarte de ruido en frontend (`vitest`, `oxlint`, `vite build`) y pruebas live contra contenedores reconstruidos. | `cliente_service_mcp/tests/test_tts_and_voice_mode.py`, `frontend/src/test/voiceAssistant.test.tsx`, `frontend/src/test/chat.test.tsx` |

---

## 3. Arquitectura del Flujo de Voz Conversacional

```text
  [Micrófono Usuario] (echoCancellation + noiseSuppression + autoGainControl)
         |
         v
  [Web Audio Filter Chain] -> BiquadFilter (highpass 150Hz -> lowpass 3600Hz) -> AnalyserNode
         |                     |-- Calibración ambientNoiseFloor (600ms + seguimiento silencioso)
         |                     |-- Puerta de proximidad: RMS >= max(0.028, floor * 2.4) x 300ms
         |                     +-- Control rápido en Input Bar: Pausa/Reanudar Mic o Push-to-Talk
         v
  [Motor STT Híbrido] (useVoiceAssistant.ts)
         |-- Ruta A (Chrome/Edge): SpeechRecognition API (dictado en vivo palabra por palabra)
         |-- Ruta B (Brave/Firefox/Fallback automático ante bloqueo o > 2.5s sin onresult):
         |      MediaRecorder (400ms slices)
         |        |-- Cada 750ms (Single-Flight Gating) -> POST /api/stt/transcribe?interim=true
         |        |      -> Pinta palabras progresivas en vivo dentro del <input> inferior
         |        +-- Silencio final -> Aborta interim -> Reutiliza o cierra POST /api/stt/transcribe
         |             -> Whisper CPU int8 (beam_size=1, filtros anti-alucinación)
         v
  [Filtro de Calidad + Pausa Inteligente] (isValidSpeechTurn)
         |-- Descarta ruido/stopwords sueltas ("es", "eh", "mm", <3 chars) y bucles repetitivos
         |-- Espera 1450ms (2200ms si termina en conector español colgante: "de", "para", ...)
         v
  [POST /api/chat/stream] (voice_mode=true, watchdogs 15s chunk / 25s total)
         |-- Fast-Path (< 10ms) o Gemini 3.5 Flash Lite Streaming (prefijo cacheable + tono hablado)
         |-- Protegido ante Barge-In con activeRequestIdRef (nunca congela "Consultando sistema...")
         v
  [Segmentación por Oración] -> fetchSentenceAudioBlob() -> [POST /api/tts/stream]
         |-- Hit Redis DB 3 (`coffee:tts:<sha256>`) -----> Streaming MP3 inmediato (~4.5 ms)
         |-- Miss -> clean_text_for_speech() -> edge-tts (es-EC-AndreaNeural) -> MP3 stream + DB 3
         v
  [Cola HTMLAudio + Web Speech Fallback] <=== Interrupción inmediata (Barge-In) al hablar, teclear o "Detener"
```

---

## 4. Variables de Entorno Incorporadas

Las nuevas variables quedaron documentadas en `.env.example`, `cliente_service_mcp/.env.example`, `cliente_service_mcp/mcp_service/config.py` y `docker-compose.yml`:

| Variable | Servicio | Valor por Defecto | Propósito |
| :--- | :--- | :--- | :--- |
| `TTS_ENABLED` | `mcp-client` | `true` | Habilita o deshabilita el endpoint neuronal `/api/tts/stream`. |
| `TTS_VOICE` | `mcp-client` | `es-EC-AndreaNeural` | Voz neuronal por defecto (configurable a `es-MX-DaliaNeural`, `es-CO-SalomeNeural`, etc.). |
| `TTS_RATE` | `mcp-client` | `+4%` | Velocidad relativa de locución aplicada por `edge-tts`. |
| `TTS_PITCH` | `mcp-client` | `+0Hz` | Ajuste tonal de salida de voz en Hertz. |
| `TTS_CACHE_TTL_SECONDS` | `mcp-client` | `600` | Tiempo de retención de clips MP3 en Redis DB 3 (`<= 250 KB/entrada`). |
| `STT_ENABLED` | `mcp-client` | `true` | Habilita o deshabilita el endpoint local de transcripción `/api/stt/transcribe`. |
| `STT_MODEL_SIZE` | `mcp-client` | `base` | Tamaño de modelo `faster-whisper` cargado en CPU (`int8`). |
| `STT_LANGUAGE` | `mcp-client` | `es` | Idioma objetivo para transcripción y filtrado VAD de `faster-whisper`. |
| `STT_CACHE_DIR` | `mcp-client` | `/app/.cache/whisper` *(en contenedor)* | Directorio persistente en volumen Docker (`whisper_cache`) para evitar redescargas. |

---

## 5. Evidencia de Pruebas Automatizadas y Métricas Reales

### 5.1 Suites de Pruebas y Compilación
- **Backend IA (`pytest -q` en `cliente_service_mcp`):** **`73 passed in 3.29s`** (`0` fallos, `0` omitidos). Incluye cobertura unitaria e integración de `clean_text_for_speech`, `POST /api/tts/stream`, `POST /api/stt/transcribe` (`?interim=true` y final), parámetros de baja latencia (`beam_size=1`, `condition_on_previous_text=False`), filtros anti-alucinación (descarte de `"es"`, bucles repetitivos y `no_speech_prob`), manejo seguro de frases truncadas, normalización/campo `stockQuantity` en `create_coffee_product`, Fast-Path administrativo (`Resumen de ventas`, `Clientes registrados`) y garantía de evento `done` ante timeouts/excepciones.
- **Frontend (`vitest run --run`, `oxlint`, `tsc -b && vite build`):** **`8` archivos / `36 passed (36)`** (`0` fallos), **`0` errores en `oxlint`** y compilación de producción Vite limpia (`727 ms`).

### 5.2 Verificaciones en Vivo sobre Contenedores Docker Reconstruidos
Mediciones ejecutadas contra el entorno completo activo (`docker compose up --build -d mcp-client frontend`, 6 servicios en estado `healthy`) atravesando Nginx (`http://localhost:3000`):

| Endpoint / Escenario Real Medido | Antes (Pre-optimización STT) | Resultado Actual Verificado (Docker Vivo) | Observación Técnica |
| :--- | :---: | :---: | :--- |
| **`POST /api/tts/stream` (MISS `edge-tts`, `38,160 bytes` MP3)** | No existía | **`1,516.82 ms` TTFB** (`1,841.08 ms` total) | Síntesis neuronal gratuita `es-EC-AndreaNeural` vía streaming |
| **`POST /api/tts/stream` (HIT Redis DB 3, `38,160 bytes` MP3)** | No existía | **`4.47 ms` TTFB** (`4.57 ms` total) | Reproducción instantánea en repeticiones frecuentes (`X-TTS-Cache: HIT`) |
| **`POST /api/stt/transcribe?interim=true`** *(Audio hablado 17.1 KB)* | `1,354.71–1,448.07 ms` | **`896.27 ms`** (`900.9 ms` e2e cálido) / **`1,030.34 ms`** (1.ª llamada) | Previsualización progresiva **~35% más rápida** con `beam_size=1` y `vad_filter=False` |
| **`POST /api/stt/transcribe` final (`interim=false`)** *(Audio hablado)* | `1,354.71–1,448.07 ms` | **`985.67–998.86 ms`** (`1,000.8–1,004.0 ms` e2e) | Silero VAD estricto (`threshold=0.65`) + filtros anti-alucinación, bajando de `~1.38 s` a **`< 1.0 s`** |
| **`POST /api/stt/transcribe` ruido de oficina** *(WAV 1 s zumbido bajo)* | Propenso a fragmentos sueltos | **`91.16 ms`** (`96.1 ms` e2e) → **`text: ""`** | Rechazo limpio sin emitir falsos positivos ni alucinaciones |
| **`POST /api/chat/stream` consulta dictada incompleta (`voice_mode=true`)** | Riesgo de búsqueda vacía / cuelgue visual | **`5.14 ms` TTFT** (`5.28 ms` backend / `22.41 ms` e2e) | Fast-Path `clarify_incomplete_query` solicita aclaración y cierra con `event: done` |
