"""
Limitador de tasa por ventana deslizante (`RateLimiter`) en memoria por `client_id`.
Protege los endpoints de chat, voz STT y síntesis TTS contra abuso por fuerza bruta,
denegación de servicio (DoS) y agotamiento de cuota de la API de Gemini.
"""

from collections import defaultdict, deque
import time
from typing import Dict
from mcp_service.config import settings


class RateLimiter:
    """
    Controlador de cuota en ventana deslizante O(1) amortizado usando `deque` de timestamps por cliente.
    Se aplica en `chatbot_agent` (chat texto/stream) y directamente en `client_app.py` (`/api/tts/stream`, `/api/stt/transcribe`).
    """

    def __init__(self, max_requests: int = settings.RATE_LIMIT_REQUESTS_PER_MINUTE, window_seconds: float = 60.0):
        """Configura el tope `max_requests` dentro de la ventana temporal `window_seconds` (por defecto 60 RPM)."""
        self.max_requests = max_requests
        self.window_seconds = window_seconds
        self._history: Dict[str, deque] = defaultdict(deque)

    def is_allowed(self, client_id: str) -> bool:
        """
        Evalúa y registra si `client_id` puede ejecutar una nueva petición dentro de la ventana activa.
        Purga marcas de tiempo expiradas antes de comparar contra `max_requests`; retorna `False` si excede el cupo.
        """
        now = time.time()
        client_queue = self._history[client_id]

        # Descarta marcas fuera de la ventana deslizante para evitar crecimiento indefinido
        while client_queue and (now - client_queue[0]) > self.window_seconds:
            client_queue.popleft()

        if len(client_queue) >= self.max_requests:
            return False

        client_queue.append(now)
        return True

    def get_remaining(self, client_id: str) -> int:
        """Retorna el número de peticiones disponibles restantes para `client_id` en la ventana vigente."""
        now = time.time()
        client_queue = self._history[client_id]
        while client_queue and (now - client_queue[0]) > self.window_seconds:
            client_queue.popleft()
        return max(0, self.max_requests - len(client_queue))

    def reset(self, client_id: str | None = None) -> None:
        """Reinicia los contadores de tasa para un cliente puntual o para todo el registro en pruebas."""
        if client_id:
            self._history.pop(client_id, None)
        else:
            self._history.clear()


# Singleton compartido entre endpoints HTTP y el agente conversacional
rate_limiter = RateLimiter()
