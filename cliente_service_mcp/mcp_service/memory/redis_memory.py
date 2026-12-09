"""
Gestor de memoria conversacional por usuario en Redis DB 0 (`ConversationMemory`).
Mantiene una ventana deslizante acotada de turnos (`coffee:chat:history:{client_id}`) con TTL de 2h,
lectura compartida de `coffee:catalog:version`, wrappers asíncronos y fallback en memoria.
"""

import asyncio
import json
import logging
import os
from collections import defaultdict
from typing import Dict, List

logger = logging.getLogger(__name__)

# Almacén de respaldo en memoria del proceso cuando Redis DB 0 no está disponible
_in_memory_store: Dict[str, List[Dict[str, str]]] = defaultdict(list)


class ConversationMemory:
    """
    Administra el historial de conversación aislado por `client_id` sobre Redis DB 0.
    Interactúa con `chatbot_agent.py` (pre-fetch paralelo y persistencia en segundo plano)
    y con `tool_cache.py` mediante el marcador compartido de versión de catálogo.
    """

    def __init__(self):
        """Inicializa el pool Redis DB 0 (con timeouts estrictos de 0.5s) o activa respaldo en memoria."""
        self.redis_client = None
        default_redis_host = "127.0.0.1" if os.name == "nt" else "redis"
        redis_host = os.getenv("REDIS_HOST", default_redis_host)
        redis_port = int(os.getenv("REDIS_PORT", "6379"))
        redis_url = os.getenv("REDIS_URL")

        try:
            import redis
            if redis_url:
                self.redis_client = redis.Redis.from_url(
                    redis_url,
                    decode_responses=True,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
            else:
                pool = redis.ConnectionPool(
                    host=redis_host,
                    port=redis_port,
                    db=0,
                    decode_responses=True,
                    max_connections=32,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
                self.redis_client = redis.Redis(connection_pool=pool)
            self.redis_client.ping()
            logger.info("Redis Conversation Memory (DB 0) connected to %s:%s", redis_host, redis_port)
        except Exception as exc:
            logger.warning("Redis DB 0 not reachable (%s). Falling back to in-process memory.", exc)
            self.redis_client = None

    def _get_key(self, client_id: str) -> str:
        """Normaliza el `client_id` en la llave Redis aislada `coffee:chat:history:{id}`."""
        clean_id = (client_id or "default_user").replace(" ", "_")
        return f"coffee:chat:history:{clean_id}"

    def get_history(self, client_id: str, max_messages: int = 12) -> List[Dict[str, str]]:
        """
        Recupera los últimos `max_messages` mensajes de la conversación del cliente (ventana deslizante).
        Parámetros: `client_id` del token JWT y límite de mensajes. Retorna lista ordenada `[{"role", "content"}]`.
        """
        key = self._get_key(client_id)
        if self.redis_client:
            try:
                raw_items = self.redis_client.lrange(key, -max_messages, -1)
                history = []
                for item in raw_items:
                    try:
                        parsed = json.loads(item)
                        if isinstance(parsed, dict) and "content" in parsed:
                            history.append(parsed)
                    except Exception:
                        pass
                return history
            except Exception as e:
                logger.warning("Error reading history from Redis DB 0: %s", e)

        return _in_memory_store[client_id][-max_messages:]

    async def aget_history(self, client_id: str, max_messages: int = 12) -> List[Dict[str, str]]:
        """Wrapper asíncrono sin bloqueo (`asyncio.to_thread`) para recuperar historial en `asyncio.gather`."""
        return await asyncio.to_thread(self.get_history, client_id, max_messages)

    def add_turn(
        self,
        client_id: str,
        user_message: str,
        model_reply: str,
        ttl_seconds: int = 7200,
    ) -> None:
        """
        Persiste atómicamente (pipeline RPUSH + LTRIM + EXPIRE) un turno usuario/modelo en Redis DB 0.
        Trunca mensajes extensos (1200/1500 chars) y limita la lista a 20 mensajes para acotar el tamaño del prompt.
        """
        key = self._get_key(client_id)
        # Compacta mensajes para evitar inflación de tokens en el historial futuro
        compact_user = (user_message or "")[:1200]
        compact_reply = (model_reply or "")[:1500]
        user_entry = json.dumps({"role": "user", "content": compact_user}, ensure_ascii=False)
        model_entry = json.dumps({"role": "model", "content": compact_reply}, ensure_ascii=False)

        if self.redis_client:
            try:
                pipe = self.redis_client.pipeline()
                pipe.rpush(key, user_entry, model_entry)
                pipe.ltrim(key, -20, -1)
                pipe.expire(key, ttl_seconds)
                pipe.execute()
                return
            except Exception as e:
                logger.warning("Error saving turn to Redis DB 0: %s", e)

        _in_memory_store[client_id].append({"role": "user", "content": compact_user})
        _in_memory_store[client_id].append({"role": "model", "content": compact_reply})
        if len(_in_memory_store[client_id]) > 20:
            _in_memory_store[client_id] = _in_memory_store[client_id][-20:]

    async def aadd_turn(
        self,
        client_id: str,
        user_message: str,
        model_reply: str,
        ttl_seconds: int = 7200,
    ) -> None:
        """Wrapper asíncrono no bloqueante para guardar el turno en segundo plano al finalizar la respuesta."""
        await asyncio.to_thread(self.add_turn, client_id, user_message, model_reply, ttl_seconds)

    def get_shared_catalog_version(self) -> str:
        """
        Lee el marcador `coffee:catalog:version` escrito por Spring Boot en Redis DB 0.
        Permite invalidación coordinada entre backend Java y cachés IA (DB 2 / DB 3) ante cambios del catálogo.
        """
        if not self.redis_client:
            return "0"
        try:
            val = self.redis_client.get("coffee:catalog:version")
            return str(val) if val is not None else "0"
        except Exception:
            return "0"

    def clear(self, client_id: str) -> None:
        """Elimina por completo el historial de conversación de un `client_id` en Redis DB 0 y memoria local."""
        key = self._get_key(client_id)
        if self.redis_client:
            try:
                self.redis_client.delete(key)
            except Exception:
                pass
        _in_memory_store.pop(client_id, None)


# Singleton global consumido por el agente conversacional
conversation_memory = ConversationMemory()
