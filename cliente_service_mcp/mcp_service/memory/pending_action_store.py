"""
Almacén de confirmación en dos pasos / Human-in-the-Loop (2FA) sobre Redis DB 1.
Persiste solicitudes administrativas destructivas (`coffee:pending_action:{client_id}`) con TTL estricto de 60s
y respaldo en memoria local; colabora con `gemini_service.py` y `chatbot_agent.py`.
"""

import asyncio
import json
import logging
import os
import time
from typing import Any, Dict, Optional, Tuple

try:
    import redis
except ImportError:
    redis = None

logger = logging.getLogger("mcp-pending-actions")


class PendingActionStore:
    """
    Gestor de acciones críticas pendientes (como reseteo total de catálogo) aislado en Redis DB 1.
    Evita colisiones con el historial de chat (DB 0) y garantiza expiración automática tras 60 segundos.
    """

    def __init__(self):
        """Configura parámetros de conexión a Redis DB 1 y diccionario de respaldo con TTL en proceso."""
        default_redis_host = "127.0.0.1" if os.name == "nt" else "redis"
        self.host = os.getenv("REDIS_HOST", default_redis_host)
        self.port = int(os.getenv("REDIS_PORT", "6379"))
        self._client: Optional[Any] = None
        self._connect_attempted_at: float = 0.0
        self._memory_fallback: Dict[str, Tuple[float, Dict[str, Any]]] = {}

    def _get_redis(self) -> Optional[Any]:
        """
        Obtiene o inicializa el pool Redis DB 1 con cooldown de 15s entre reintentos fallidos.
        Impide bloquear peticiones en cada turno si Redis está temporalmente fuera de servicio.
        """
        if self._client is not None:
            return self._client
        if redis is None:
            return None
        # Cooldown de 15 segundos para evitar reconexiones bloqueantes por cada request cuando Redis no responde
        now = time.monotonic()
        if (now - self._connect_attempted_at) < 15.0 and self._connect_attempted_at > 0:
            return None
        self._connect_attempted_at = now
        try:
            pool = redis.ConnectionPool(
                host=self.host,
                port=self.port,
                db=1,  # DB 1 reservada exclusivamente para tokens 2FA de acciones pendientes
                decode_responses=True,
                max_connections=16,
                socket_connect_timeout=0.5,
                socket_timeout=0.5,
            )
            r = redis.Redis(connection_pool=pool)
            r.ping()
            self._client = r
            return self._client
        except Exception as exc:
            logger.warning("Could not connect to Redis DB 1 for pending actions (%s). Using fallback memory.", exc)
            return None

    def store_pending_action(self, client_id: str, action_data: Dict[str, Any], ttl_seconds: int = 60) -> bool:
        """
        Registra una acción destructiva pendiente de confirmación para `client_id` con expiración `ttl_seconds` (60s).
        Parámetros: `client_id` del JWT verificado, `action_data` (acción y herramienta) y `ttl_seconds`. Retorna `True`.
        """
        key = f"coffee:pending_action:{client_id}"
        r = self._get_redis()
        if r:
            try:
                r.set(key, json.dumps(action_data, ensure_ascii=False), ex=ttl_seconds)
                logger.info("Stored pending action in Redis DB 1 for %s: %s", client_id, action_data.get("action"))
                return True
            except Exception as exc:
                logger.error("Redis DB 1 setex failed: %s", exc)
        self._memory_fallback[key] = (time.monotonic() + ttl_seconds, action_data)
        return True

    def get_pending_action(self, client_id: str) -> Optional[Dict[str, Any]]:
        """
        Recupera la acción pendiente activa para `client_id` si no ha expirado su TTL.
        Retorna el payload guardado o `None` si expiró o no existe confirmación pendiente.
        """
        key = f"coffee:pending_action:{client_id}"
        r = self._get_redis()
        if r:
            try:
                raw = r.get(key)
                if raw:
                    return json.loads(raw)
                return None
            except Exception as exc:
                logger.error("Redis DB 1 get failed: %s", exc)
        entry = self._memory_fallback.get(key)
        if not entry:
            return None
        exp, payload = entry
        if time.monotonic() > exp:
            self._memory_fallback.pop(key, None)
            return None
        return payload

    async def aget_pending_action(self, client_id: str) -> Optional[Dict[str, Any]]:
        """Wrapper asíncrono sin bloqueo (`asyncio.to_thread`) para consultar acciones pendientes desde corrutinas."""
        return await asyncio.to_thread(self.get_pending_action, client_id)

    def clear_pending_action(self, client_id: str) -> None:
        """Elimina la llave de confirmación pendiente tras ejecutar o cancelar la operación crítica (evita re-ejecución)."""
        key = f"coffee:pending_action:{client_id}"
        r = self._get_redis()
        if r:
            try:
                r.delete(key)
                logger.info("Cleared pending action from Redis DB 1 for %s", client_id)
            except Exception as exc:
                logger.error("Redis DB 1 delete failed: %s", exc)
        self._memory_fallback.pop(key, None)


# Singleton compartido para validaciones 2FA entre herramientas y enrutador de contexto
pending_action_store = PendingActionStore()
