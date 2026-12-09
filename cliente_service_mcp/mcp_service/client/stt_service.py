"""
Servicio local gratuito de Speech-to-Text (STT) basado en `faster-whisper` (CPU + cuantización int8).
Provee transcripción híbrida para navegadores donde Web Speech API falla o es bloqueada
(Brave, Firefox) mediante modelo singleton cargado bajo demanda y filtrado anti-alucinaciones.
"""

import asyncio
import io
import logging
import os
import re
import tempfile
import threading
import time
import unicodedata
from typing import Any, Dict, Iterable, List, Optional

from mcp_service.config import settings

try:
    from faster_whisper import WhisperModel
except ImportError:
    WhisperModel = None  # type: ignore[assignment,misc]

logger = logging.getLogger("mcp-stt-service")

MAX_STT_AUDIO_BYTES = 10 * 1024 * 1024  # 10 MB cap
MIN_STT_AUDIO_BYTES = 128

_NOISE_OR_STOPWORD_SINGLES = frozenset({
    "a", "ah", "ahh", "al", "con", "de", "del", "eh", "ehh", "el", "en",
    "es", "este", "hm", "hmm", "la", "las", "le", "lo", "los", "me",
    "mi", "mm", "mmm", "ni", "no", "o", "oh", "ooh", "para", "pero",
    "por", "pues", "que", "se", "si", "sin", "su", "te", "tu", "u",
    "uh", "um", "umm", "un", "una", "uno", "y", "ya",
})

_HALLUCINATION_PHRASES = (
    "subtitulos",
    "subtitulado",
    "subtitles",
    "gracias por ver",
    "thank you for watching",
    "thanks for watching",
    "amara.org",
    "suscribete",
    "dale like",
    "no olvides darle",
    "nos vemos en el proximo",
)

_HALLUCINATION_EXACT = frozenset({
    "you",
    "mbc",
    "sbs",
    "yts",
    "transcripcion",
    "musica",
    "risas",
    "aplausos",
})


def _strip_accents_lower(text: str) -> str:
    """Normaliza a minúsculas y remueve tildes Unicode para comparar alucinaciones de Whisper."""
    nfkd = unicodedata.normalize("NFKD", text.lower())
    return "".join(ch for ch in nfkd if not unicodedata.combining(ch))


def _has_repetitive_loop(words: List[str]) -> bool:
    """Detecta bucles evidentes de repetición alucinada (n-gramas repetidos 3+ veces o >=70% dominante)."""
    total = len(words)
    if total >= 3:
        for ngram_len in (1, 2, 3):
            limit = total - ngram_len * 3
            if limit < 0:
                continue
            for idx in range(limit + 1):
                first = words[idx : idx + ngram_len]
                second = words[idx + ngram_len : idx + ngram_len * 2]
                third = words[idx + ngram_len * 2 : idx + ngram_len * 3]
                if first == second == third:
                    return True
    if total >= 6:
        freq: Dict[str, int] = {}
        for w in words:
            freq[w] = freq.get(w, 0) + 1
        if max(freq.values()) / total >= 0.70:
            return True
    return False


def filter_stt_text(text: str, *, interim: bool = False) -> str:
    """
    Post-procesa la salida de Whisper para descartar alucinaciones en silencio, bucles
    repetitivos y fragmentos aislados de ruido ambiental o palabras sueltas (en turnos finales).
    """
    if not text:
        return ""

    # Paso 1: Remover anotaciones escénicas tipo [Música], (risas) y símbolos musicales
    cleaned = re.sub(r"[\[\(][^\]\)]{1,40}[\]\)]", " ", text)
    cleaned = re.sub(r"[♪♫]+", " ", cleaned)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    if not cleaned:
        return ""

    # Paso 2: Normalizar y contrastar contra frases alucinadas clásicas y loops de n-gramas
    normalized = _strip_accents_lower(cleaned)
    words = re.findall(r"[a-z0-9]+", normalized)
    if not words:
        return ""

    joined_norm = " ".join(words)
    if joined_norm in _HALLUCINATION_EXACT:
        return ""
    for phrase in _HALLUCINATION_PHRASES:
        if phrase in joined_norm:
            return ""

    if _has_repetitive_loop(words):
        return ""

    # Paso 3: En transcripción final descartar sílabas < 3 letras o conectores sueltos por ruido
    if not interim:
        useful_chars = "".join(words)
        if len(useful_chars) < 3:
            return ""
        if len(words) == 1 and words[0] in _NOISE_OR_STOPWORD_SINGLES:
            return ""

    return cleaned


def collect_filtered_segments(segments: Iterable[Any], *, interim: bool = False) -> str:
    """Une los segmentos válidos de Whisper filtrando por `no_speech_prob` (>0.60) y `avg_logprob` (<-0.85)."""
    parts: List[str] = []
    for seg in segments:
        no_speech_prob = getattr(seg, "no_speech_prob", None)
        if isinstance(no_speech_prob, (int, float)) and no_speech_prob > 0.60:
            continue
        avg_logprob = getattr(seg, "avg_logprob", None)
        if isinstance(avg_logprob, (int, float)) and avg_logprob < -0.85:
            continue
        raw_text = getattr(seg, "text", None)
        if raw_text:
            text_str = str(raw_text).strip()
            if text_str:
                parts.append(text_str)
    joined = " ".join(parts).strip()
    return filter_stt_text(joined, interim=interim)

_CONTENT_TYPE_SUFFIX_MAP: Dict[str, str] = {
    "audio/webm": ".webm",
    "video/webm": ".webm",
    "audio/ogg": ".ogg",
    "audio/opus": ".ogg",
    "audio/wav": ".wav",
    "audio/x-wav": ".wav",
    "audio/wave": ".wav",
    "audio/mpeg": ".mp3",
    "audio/mp3": ".mp3",
    "audio/mp4": ".m4a",
    "audio/x-m4a": ".m4a",
}


class LocalSTTService:
    """
    Envoltorio singleton de `WhisperModel` cargado de forma perezosa usando CPU + `int8` y filtro VAD.
    """

    def __init__(self) -> None:
        """Inicializa el contenedor thread-safe para cargar el modelo Whisper una sola vez."""
        self._model: Optional[Any] = None
        self._model_size_loaded: Optional[str] = None
        self._lock = threading.Lock()

    def _get_or_load_model(self) -> Any:
        """Carga (con double-checked locking) el modelo `faster-whisper` cacheado en disco."""
        desired_size = (getattr(settings, "STT_MODEL_SIZE", "base") or "base").strip()
        if self._model is not None and self._model_size_loaded == desired_size:
            return self._model

        if WhisperModel is None:
            raise RuntimeError("faster-whisper package is not installed.")

        with self._lock:
            if self._model is not None and self._model_size_loaded == desired_size:
                return self._model

            cache_dir = (getattr(settings, "STT_CACHE_DIR", "") or "").strip() or None
            if cache_dir:
                os.makedirs(cache_dir, exist_ok=True)

            t0 = time.perf_counter()
            model = WhisperModel(
                desired_size,
                device="cpu",
                compute_type="int8",
                download_root=cache_dir,
            )
            self._model = model
            self._model_size_loaded = desired_size
            logger.info(
                "faster-whisper model '%s' (cpu/int8) ready in %.1f ms (cache=%s)",
                desired_size,
                (time.perf_counter() - t0) * 1000.0,
                cache_dir or "default",
            )
            return self._model

    def _decode_audio_compatible(self, input_path: str) -> Any:
        """Decodifica audio manualmente a PCM float32 mono 16kHz usando PyAV si el codec falla en `faster-whisper`."""
        import av
        import numpy as np
        from faster_whisper.audio import _group_frames, _ignore_invalid_frames, _resample_frames

        resampler = av.audio.resampler.AudioResampler(
            format="s16",
            layout="mono",
            rate=16000,
        )
        raw_buffer = io.BytesIO()
        dtype = None
        with av.open(input_path, mode="r") as container:
            frames = container.decode(audio=0)
            frames = _ignore_invalid_frames(frames)
            frames = _group_frames(frames, 500000)
            frames = _resample_frames(frames, resampler)
            for frame in frames:
                arr = frame.to_ndarray()
                dtype = arr.dtype
                raw_buffer.write(arr)
        if dtype is None:
            return np.zeros(0, dtype=np.float32)
        return np.frombuffer(raw_buffer.getbuffer(), dtype=dtype).astype(np.float32) / 32768.0

    @staticmethod
    def _build_transcribe_kwargs(eff_lang: str, *, interim: bool = False) -> Dict[str, Any]:
        """Construye hiperparámetros optimizados de baja latencia (`beam_size=1`, `vad_filter` en finales)."""
        kwargs: Dict[str, Any] = {
            "language": eff_lang,
            "beam_size": 1,
            "best_of": 1,
            "without_timestamps": True,
            "condition_on_previous_text": False,
            "temperature": 0.0,
            "no_speech_threshold": 0.65,
            "log_prob_threshold": -0.80,
            "compression_ratio_threshold": 1.9,
            "vad_filter": not interim,
        }
        if not interim:
            kwargs["vad_parameters"] = {
                "threshold": 0.65,
                "min_speech_duration_ms": 300,
                "min_silence_duration_ms": 400,
            }
        return kwargs

    def _transcribe_sync(
        self,
        audio_bytes: bytes,
        suffix: str,
        language: Optional[str] = None,
        interim: bool = False,
    ) -> Dict[str, Any]:
        """Ejecuta la transcripción síncrona sobre archivo temporal eliminándolo siempre en `finally`."""
        t0 = time.perf_counter()
        model = self._get_or_load_model()
        eff_lang = (language or getattr(settings, "STT_LANGUAGE", "es") or "es").strip()
        transcribe_kwargs = self._build_transcribe_kwargs(eff_lang, interim=interim)

        tmp_path = None
        try:
            with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
                tmp.write(audio_bytes)
                tmp_path = tmp.name

            try:
                segments, _info = model.transcribe(tmp_path, **transcribe_kwargs)
            except TypeError as exc:
                if "metadata_errors" not in str(exc):
                    raise
                audio_np = self._decode_audio_compatible(tmp_path)
                if len(audio_np) == 0:
                    return {"text": "", "duration_ms": round((time.perf_counter() - t0) * 1000.0, 2)}
                segments, _info = model.transcribe(audio_np, **transcribe_kwargs)

            text = collect_filtered_segments(segments, interim=interim)
        finally:
            if tmp_path and os.path.exists(tmp_path):
                try:
                    os.remove(tmp_path)
                except OSError:
                    pass

        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        return {
            "text": text,
            "duration_ms": round(elapsed_ms, 2),
        }

    async def warm_model(self) -> None:
        """Precalienta el modelo Whisper CPU en segundo plano sin bloquear el arranque ASGI."""
        if not getattr(settings, "STT_ENABLED", True) or WhisperModel is None:
            return
        try:
            await asyncio.to_thread(self._get_or_load_model)
        except Exception as exc:
            logger.debug("Background Whisper warmup skipped/deferred: %s", exc)

    async def transcribe_audio(
        self,
        audio_bytes: bytes,
        *,
        filename: Optional[str] = None,
        content_type: Optional[str] = None,
        language: Optional[str] = None,
        interim: bool = False,
    ) -> Dict[str, Any]:
        """Valida tamaño/formato del audio (128B - 10MB) y delega la inferencia a `asyncio.to_thread`."""
        if not audio_bytes or len(audio_bytes) < MIN_STT_AUDIO_BYTES:
            raise ValueError("EMPTY_AUDIO")
        if len(audio_bytes) > MAX_STT_AUDIO_BYTES:
            raise ValueError("AUDIO_TOO_LARGE")

        suffix = ".webm"
        if filename and "." in filename:
            ext = "." + filename.rsplit(".", 1)[-1].lower().strip()
            if ext in (".webm", ".ogg", ".wav", ".mp3", ".m4a", ".mp4"):
                suffix = ext
        elif content_type:
            ct_base = content_type.split(";", 1)[0].strip().lower()
            suffix = _CONTENT_TYPE_SUFFIX_MAP.get(ct_base, ".webm")

        return await asyncio.to_thread(
            self._transcribe_sync,
            audio_bytes,
            suffix,
            language,
            interim,
        )


stt_service = LocalSTTService()
