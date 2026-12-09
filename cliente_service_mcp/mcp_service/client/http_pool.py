"""
Gestor de pools HTTP keep-alive persistentes vinculados al event loop (`_LOOP_POOLS`).
Mantiene clientes `httpx.AsyncClient` por servicio (`gemini`, `backend`, `mcp`) para eliminar
handshakes TCP/TLS por turno y aislar de forma segura cada loop mediante `WeakKeyDictionary`.
"""

import asyncio
import logging
from typing import Dict, Optional
import weakref
import httpx

logger = logging.getLogger("mcp-http-pool")

# Diccionario débil por asyncio loop: evita fugas de memoria y colisiones entre loops de `pytest-asyncio`
_LOOP_POOLS: "weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, Dict[str, httpx.AsyncClient]]" = (
    weakref.WeakKeyDictionary()
)


def _create_client(timeout: float, max_connections: int = 100, max_keepalive: int = 30) -> httpx.AsyncClient:
    """Construye un `httpx.AsyncClient` con conexión persistente (`keep-alive`) y límites de concurrencia."""
    return httpx.AsyncClient(
        timeout=httpx.Timeout(timeout=timeout, connect=3.0),
        limits=httpx.Limits(
            max_connections=max_connections,
            max_keepalive_connections=max_keepalive,
            keepalive_expiry=60.0,
        ),
        headers={"Connection": "keep-alive"},
    )


def get_pooled_client(service_name: str, timeout: float = 10.0) -> Optional[httpx.AsyncClient]:
    """
    Obtiene o crea el `httpx.AsyncClient` persistente para `service_name` en el event loop activo.
    Parámetros: `service_name` ('gemini', 'backend', 'mcp') y `timeout` en segundos.
    Retorna el cliente reutilizable o `None` si se invoca fuera de un event loop asyncio en ejecución.
    """
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return None

    clients = _LOOP_POOLS.get(loop)
    if clients is None:
        clients = {}
        _LOOP_POOLS[loop] = clients

    client = clients.get(service_name)
    if client is None or client.is_closed:
        # Gemini usa límites diferenciados respecto al tráfico interno hacia Spring Boot y MCP Server
        max_conn = 60 if service_name == "gemini" else 80
        keepalive = 20 if service_name == "gemini" else 30
        client = _create_client(timeout=timeout, max_connections=max_conn, max_keepalive=keepalive)
        clients[service_name] = client
    return client


async def close_loop_pools() -> None:
    """Cierra ordenadamente todos los clientes HTTP persistentes asociados al event loop actual durante el apagado."""
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return

    clients = _LOOP_POOLS.pop(loop, None)
    if not clients:
        return

    for name, client in list(clients.items()):
        if client and not client.is_closed:
            try:
                await client.aclose()
            except Exception as exc:
                logger.debug("Error closing pooled client %s: %s", name, exc)
