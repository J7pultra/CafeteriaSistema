"""
Servicio Text-to-Speech (TTS) neuronal en streaming para Modo Voz Conversacional.
Utiliza voces neuronales gratuitas de `edge-tts` con caché binaria MP3 en Redis DB 3 (<=250 KB/entrada)
y fallback LRU en memoria local para reproducción casi instantánea de respuestas frecuentes.
"""

import asyncio
from collections import OrderedDict
import hashlib
import logging
import re
import time
from typing import Any, AsyncIterator, List, Optional, Tuple

from mcp_service.config import settings

try:
    import edge_tts
except ImportError:
    edge_tts = None  # type: ignore[assignment]

try:
    import redis
except ImportError:
    redis = None

logger = logging.getLogger("mcp-tts-service")

TTS_CACHE_PREFIX = "coffee:tts:"
MAX_TTS_CACHE_BYTES = 250 * 1024  # 250 KB cap per cached utterance
_VOICE_RE = re.compile(r"^[a-z]{2,3}-[A-Z]{2}-[A-Za-z0-9]+Neural$")
_RATE_RE = re.compile(r"^[+-]\d{1,3}%$")
_PITCH_RE = re.compile(r"^[+-]\d{1,3}Hz$")

_PRICE_DECIMAL_RE = re.compile(
    r"\$\s*(\d+)[.,](\d{2})(?:\s*(?:USD|dólares|dolares))?",
    re.IGNORECASE,
)
_PRICE_INT_RE = re.compile(
    r"\$\s*(\d+)(?:\s*(?:USD|dólares|dolares))?",
    re.IGNORECASE,
)
_MD_LINK_RE = re.compile(r"\[([^\]]+)\]\((?:https?://|mailto:|/)[^\)]+\)")
_BARE_URL_RE = re.compile(r"https?://\S+")
_CODE_FENCE_RE = re.compile(r"```[\s\S]*?```")
_INLINE_CODE_RE = re.compile(r"`([^`]+)`")
_TABLE_SEP_RE = re.compile(r"^\s*\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$", re.MULTILINE)
_EMOJI_RE = re.compile(
    r"[\U0001F300-\U0001FAFF\U00002600-\U000027BF\U0001F000-\U0001F2FF\uFE0F\u200D]+"
)


def _format_price_decimal(match: re.Match[str]) -> str:
    """Convierte importes decimales (`$2.50`) en lectura natural hablada (`2 dólares con 50 centavos`)."""
    dollars = int(match.group(1))
    cents_str = match.group(2)
    cents = int(cents_str)
    dollar_unit = "dólar" if dollars == 1 else "dólares"
    if cents == 0:
        return f"{dollars} {dollar_unit}"
    cent_unit = "centavo" if cents == 1 else "centavos"
    return f"{dollars} {dollar_unit} con {cents} {cent_unit}"


def _format_price_int(match: re.Match[str]) -> str:
    """Convierte precios enteros (`$5`) a texto pronunciable en español."""
    dollars = int(match.group(1))
    dollar_unit = "dólar" if dollars == 1 else "dólares"
    return f"{dollars} {dollar_unit}"


def clean_text_for_speech(text: str) -> str:
    """
    Limpia texto Markdown del LLM para locución natural en español:
    - Conserva etiquetas de enlaces `[etiqueta](url)`, elimina bloques de código, tablas y emojis.
    - Normaliza precios (`$2.50 USD` -> `2 dólares con 50 centavos`), porcentajes y siglas (`SKU` -> `código`).
    - Convierte saltos de línea en pausas limpias con puntuación válida.
    """
    if not text or not isinstance(text, str):
        return ""

    clean = text.replace("\r\n", "\n").replace("\r", "\n")
    # Strip invisible zero-width chars
    clean = re.sub(r"[\u200b\u200c\u200d\ufeff]", "", clean)

    # Remove code fences completely and unwrap inline backticks
    clean = _CODE_FENCE_RE.sub(" ", clean)
    clean = _INLINE_CODE_RE.sub(r"\1", clean)

    # Links & URLs
    clean = _MD_LINK_RE.sub(r"\1", clean)
    clean = _BARE_URL_RE.sub("", clean)

    # Tables & horizontal rules
    clean = _TABLE_SEP_RE.sub("\n", clean)
    clean = re.sub(r"^\s*[-*_]{3,}\s*$", "\n", clean, flags=re.MULTILINE)
    clean = clean.replace("|", ", ")

    # Normalize prices, currencies, acronyms, and symbols before stripping markdown
    clean = _PRICE_DECIMAL_RE.sub(_format_price_decimal, clean)
    clean = _PRICE_INT_RE.sub(_format_price_int, clean)
    clean = re.sub(r"\bUSD\b", "dólares", clean, flags=re.IGNORECASE)
    clean = re.sub(r"\bSKU\b", "código", clean, flags=re.IGNORECASE)
    clean = clean.replace("<=", " menor o igual a ").replace(">=", " mayor o igual a ")
    clean = re.sub(r"(\d)\s*%", r"\1 por ciento", clean)
    clean = re.sub(r"(\w)\s*/\s*(\w)", r"\1 o \2", clean)
    clean = clean.replace(" & ", " y ")

    # Strip Markdown headings, blockquotes, list bullets, emphasis markers
    clean = re.sub(r"^\s{0,3}#{1,6}\s+", "", clean, flags=re.MULTILINE)
    clean = re.sub(r"^\s{0,3}>\s?", "", clean, flags=re.MULTILINE)
    clean = re.sub(r"^\s*[-•*+]\s+", "", clean, flags=re.MULTILINE)
    clean = re.sub(r"\*{1,3}|_{1,3}|~~", "", clean)

    # Remove emojis / pictographs
    clean = _EMOJI_RE.sub(" ", clean)

    # Convert line breaks between clauses into clean spoken pauses
    lines = [ln.strip() for ln in clean.split("\n") if ln.strip()]
    joined_lines: List[str] = []
    for ln in lines:
        if ln[-1] not in ".!?:,;":
            ln = f"{ln}."
        joined_lines.append(ln)
    spoken = " ".join(joined_lines)

    # Collapse whitespace & redundant punctuation
    spoken = re.sub(r"\s+([,.;:!?])", r"\1", spoken)
    spoken = re.sub(r"([,;:])\s*\.", r".", spoken)
    spoken = re.sub(r"\.{2,}", ".", spoken)
    spoken = re.sub(r"\s{2,}", " ", spoken).strip()

    # Must contain actual pronounceable alphanumeric chars
    if not re.search(r"[A-Za-z0-9áéíóúüñÁÉÍÓÚÜÑ]", spoken):
        return ""
    return spoken


def sanitize_tts_voice(voice: Optional[str] = None) -> str:
    """Valida el nombre de voz neural (`es-EC-AndreaNeural`, etc.) frente a lista blanca regex."""
    candidate = (voice or "").strip()
    if candidate and _VOICE_RE.match(candidate):
        return candidate
    default_voice = (getattr(settings, "TTS_VOICE", "es-EC-AndreaNeural") or "es-EC-AndreaNeural").strip()
    return default_voice if _VOICE_RE.match(default_voice) else "es-EC-AndreaNeural"


def sanitize_tts_rate(rate: Optional[str] = None) -> str:
    """Valida el ajuste de velocidad prosódica (`+0%`, `-5%`) evitando inyección SSML."""
    candidate = (rate or "").strip()
    if candidate and _RATE_RE.match(candidate):
        return candidate
    default_rate = (getattr(settings, "TTS_RATE", "+0%") or "+0%").strip()
    return default_rate if _RATE_RE.match(default_rate) else "+0%"


def sanitize_tts_pitch(pitch: Optional[str] = None) -> str:
    """Valida el ajuste tonal en Hertz (`+0Hz`) evitando caracteres inválidos."""
    candidate = (pitch or "").strip()
    if candidate and _PITCH_RE.match(candidate):
        return candidate
    default_pitch = (getattr(settings, "TTS_PITCH", "+0Hz") or "+0Hz").strip()
    return default_pitch if _PITCH_RE.match(default_pitch) else "+0Hz"


def build_tts_cache_key(clean_text: str, voice: str, rate: str, pitch: str) -> str:
    """Calcula la clave SHA-256 determinista en Redis DB 3 para audio sintetizado."""
    raw = f"{voice}|{rate}|{pitch}|{clean_text}".encode("utf-8")
    return f"{TTS_CACHE_PREFIX}{hashlib.sha256(raw).hexdigest()}"


class TTSAudioService:
    """
    Transmite audio MP3 neuronal mediante `edge-tts` con caché binaria en Redis DB 3
    y caché LRU acotada en memoria local.
    """

    def __init__(
        self,
        redis_host: Optional[str] = None,
        redis_port: Optional[int] = None,
        redis_client: Optional[Any] = None,
    ):
        """Configura parámetros de conexión Redis DB 3 y LRU local (máximo 128 entradas)."""
        self.host = redis_host or settings.REDIS_HOST
        self.port = redis_port or settings.REDIS_PORT
        self._client = redis_client
        self._connect_attempted_at: float = 0.0
        self._local_lru: OrderedDict[str, Tuple[float, bytes]] = OrderedDict()
        self._max_local = 128

    def _get_redis(self) -> Optional[Any]:
        """Obtiene o reconecta de forma perezosa el cliente binario Redis DB 3 (cooldown 15s)."""
        if self._client is not None:
            return self._client
        if redis is None:
            return None
        now = time.monotonic()
        if (now - self._connect_attempted_at) < 15.0 and self._connect_attempted_at > 0:
            return None
        self._connect_attempted_at = now
        try:
            if settings.REDIS_URL:
                r = redis.Redis.from_url(
                    settings.REDIS_URL,
                    db=3,
                    decode_responses=False,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
            else:
                pool = redis.ConnectionPool(
                    host=self.host,
                    port=self.port,
                    db=3,
                    decode_responses=False,
                    max_connections=24,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
                r = redis.Redis(connection_pool=pool)
            r.ping()
            self._client = r
            logger.info("Redis TTS Audio Cache (DB 3) connected to %s:%s", self.host, self.port)
            return self._client
        except Exception as exc:
            logger.warning("Redis DB 3 unavailable for TTS cache (%s). Using local LRU fallback.", exc)
            return None

    def get_cached_audio(self, key: str) -> Optional[bytes]:
        """Busca bytes MP3 primero en LRU local y luego en Redis DB 3."""
        item = self._local_lru.get(key)
        if item is not None:
            exp, data = item
            if time.monotonic() <= exp:
                self._local_lru.move_to_end(key)
                return data
            self._local_lru.pop(key, None)

        r = self._get_redis()
        if r is not None:
            try:
                raw = r.get(key)
                if isinstance(raw, (bytes, bytearray)) and len(raw) > 0:
                    audio_bytes = bytes(raw)
                    ttl = max(10, getattr(settings, "TTS_CACHE_TTL_SECONDS", 600))
                    self._put_local(key, audio_bytes, min(ttl, 120))
                    return audio_bytes
            except Exception as exc:
                logger.debug("Redis DB 3 TTS get error: %s", exc)
        return None

    def _put_local(self, key: str, audio_bytes: bytes, ttl: int) -> None:
        """Inserta audio en LRU local respetando límite de 250 KB y expulsión FIFO."""
        if len(audio_bytes) > MAX_TTS_CACHE_BYTES:
            return
        if key in self._local_lru:
            self._local_lru.move_to_end(key)
        self._local_lru[key] = (time.monotonic() + ttl, audio_bytes)
        while len(self._local_lru) > self._max_local:
            self._local_lru.popitem(last=False)

    def store_cached_audio(self, key: str, audio_bytes: bytes) -> bool:
        """Almacena bytes MP3 sintetizados en LRU local y en Redis DB 3 con TTL."""
        if not audio_bytes or len(audio_bytes) > MAX_TTS_CACHE_BYTES:
            return False
        ttl = max(10, getattr(settings, "TTS_CACHE_TTL_SECONDS", 600))
        self._put_local(key, audio_bytes, min(ttl, 120))

        r = self._get_redis()
        if r is not None:
            try:
                r.set(key, audio_bytes, ex=ttl)
                return True
            except Exception as exc:
                logger.debug("Redis DB 3 TTS set error: %s", exc)
        return True

    async def aget_cached_audio(self, key: str) -> Optional[bytes]:
        """Versión asíncrona no bloqueante de lectura de audio en caché."""
        return await asyncio.to_thread(self.get_cached_audio, key)

    async def astore_cached_audio(self, key: str, audio_bytes: bytes) -> bool:
        """Versión asíncrona no bloqueante para persistir audio en caché."""
        return await asyncio.to_thread(self.store_cached_audio, key, audio_bytes)

    async def stream_tts_audio(
        self,
        text: str,
        *,
        voice: Optional[str] = None,
        rate: Optional[str] = None,
        pitch: Optional[str] = None,
        preloaded_cached_bytes: Optional[bytes] = None,
        trace_id: Optional[str] = None,
    ) -> AsyncIterator[bytes]:
        """
        Emite fragmentos MP3 en tiempo real desde caché (rebanadas 32KB) o vía `edge_tts`.
        Maneja cancelaciones por Barge-In o desconexión sin ensuciar logs ni guardar audio incompleto.
        """
        clean = clean_text_for_speech(text)
        if not clean:
            return

        eff_voice = sanitize_tts_voice(voice)
        eff_rate = sanitize_tts_rate(rate)
        eff_pitch = sanitize_tts_pitch(pitch)
        cache_key = build_tts_cache_key(clean, eff_voice, eff_rate, eff_pitch)

        cached = preloaded_cached_bytes
        if cached is None:
            cached = await self.aget_cached_audio(cache_key)

        if cached:
            # Deliver cached MP3 in immediate 32KB slices for near-zero TTFB
            chunk_size = 32768
            for offset in range(0, len(cached), chunk_size):
                yield cached[offset : offset + chunk_size]
            return

        if edge_tts is None:
            raise RuntimeError("edge-tts package is not installed.")

        communicate = edge_tts.Communicate(
            clean,
            voice=eff_voice,
            rate=eff_rate,
            pitch=eff_pitch,
        )

        collected: List[bytes] = []
        collected_bytes = 0
        cacheable = True
        completed = False

        try:
            async for chunk in communicate.stream():
                if chunk.get("type") == "audio":
                    data = chunk.get("data")
                    if isinstance(data, (bytes, bytearray)) and len(data) > 0:
                        raw_bytes = bytes(data)
                        if cacheable:
                            if collected_bytes + len(raw_bytes) <= MAX_TTS_CACHE_BYTES:
                                collected.append(raw_bytes)
                                collected_bytes += len(raw_bytes)
                            else:
                                cacheable = False
                                collected.clear()
                        yield raw_bytes
            completed = True
        except (asyncio.CancelledError, GeneratorExit):
            logger.debug("[traceId=%s] TTS stream cancelled by client disconnect.", trace_id or "-")
            return
        finally:
            if completed and cacheable and collected_bytes > 0:
                full_audio = b"".join(collected)
                try:
                    asyncio.create_task(self.astore_cached_audio(cache_key, full_audio))
                except RuntimeError:
                    self.store_cached_audio(cache_key, full_audio)

    def clear_all(self) -> None:
        """Vacía la LRU local y limpia la base de datos Redis DB 3 asociada."""
        self._local_lru.clear()
        r = self._get_redis()
        if r is not None:
            try:
                r.flushdb()
            except Exception:
                pass


tts_service = TTSAudioService()
