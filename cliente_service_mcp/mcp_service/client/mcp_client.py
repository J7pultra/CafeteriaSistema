"""
Cliente RPC asíncrono (`CoffeeMCPClient`) para comunicarse con el servidor de herramientas MCP.
Utiliza el pool HTTP keep-alive de `http_pool`, cachea en memoria los esquemas de herramientas con refresco periódico
y propaga `X-Correlation-Id` hacia `mcp-server`; soporta también invocación directa en memoria sobre `MCPServer`.
"""

from contextlib import asynccontextmanager
import logging
import os
import time
from typing import Any, AsyncIterator, Dict, List, Optional
import httpx
from mcp.server.mcpserver import MCPServer
from mcp_service.client.http_pool import get_pooled_client
from mcp_service.config import settings

logger = logging.getLogger("mcp-client-rpc")
# Referencia para detectar mocks de `httpx.AsyncClient` en suite de pruebas
_ORIGINAL_HTTPX_ASYNC_CLIENT = httpx.AsyncClient


class CoffeeMCPClient:
    """
    Puente de invocación de herramientas entre el agente (`chatbot_agent`, `gemini_service`, `fast_path`)
    y el microservicio `mcp-server` (o un `MCPServer` embebido en pruebas).
    """

    def __init__(
        self,
        target_server: Optional[MCPServer] = None,
        server_url: Optional[str] = None,
    ):
        """Inicializa referencia local opcional a `MCPServer`, URL HTTP remota y caché temporal de esquemas."""
        self.server = target_server
        self.server_url = (server_url or os.getenv("MCP_SERVER_URL", "")).rstrip("/")
        self._tools_cache: Optional[Any] = None
        self._tools_cache_expires_at: float = 0.0

    @asynccontextmanager
    async def _acquire_client(self, timeout: float = 3.0) -> AsyncIterator[Any]:
        """Adquiere cliente HTTP persistente del pool `"mcp"`, respetando patches de prueba sobre `httpx.AsyncClient`."""
        if httpx.AsyncClient is not _ORIGINAL_HTTPX_ASYNC_CLIENT:
            async with httpx.AsyncClient(timeout=timeout) as mocked_client:
                yield mocked_client
            return

        pooled = get_pooled_client("mcp", timeout=max(timeout, settings.MCP_TIMEOUT_SECONDS))
        if pooled is not None:
            yield pooled
            return

        async with httpx.AsyncClient(timeout=timeout) as temp_client:
            yield temp_client

    async def list_available_tools(self, force_refresh: bool = False) -> Any:
        """
        Lista las herramientas MCP registradas y sus JSON Schemas (`GET /api/tools/list` o `MCPServer`).
        Sirve desde caché en memoria vigente (`TOOLS_SCHEMA_REFRESH_SECONDS`) para evitar saltos HTTP redundantes;
        ante fallo de red retorna el último esquema cacheado en memoria como degradación elegante.
        """
        now = time.monotonic()
        if not force_refresh and self._tools_cache is not None and now < self._tools_cache_expires_at:
            return self._tools_cache

        if self.server_url:
            try:
                async with self._acquire_client(timeout=3.0) as client:
                    resp = await client.get(f"{self.server_url}/api/tools/list")
                    if resp.status_code == 200:
                        data = resp.json()
                        self._tools_cache = data
                        self._tools_cache_expires_at = now + max(10, settings.TOOLS_SCHEMA_REFRESH_SECONDS)
                        return data
            except Exception as exc:
                logger.debug("Error fetching /api/tools/list from %s: %s", self.server_url, exc)
                if self._tools_cache is not None:
                    return self._tools_cache

        if not self.server:
            return self._tools_cache if self._tools_cache is not None else []

        tools = await self.server.list_tools()
        result = []
        for t in tools:
            schema = getattr(t, "input_schema", getattr(t, "inputSchema", {}))
            result.append({
                "name": t.name,
                "description": t.description,
                "inputSchema": schema,
            })
        self._tools_cache = result
        self._tools_cache_expires_at = now + max(10, settings.TOOLS_SCHEMA_REFRESH_SECONDS)
        return result

    async def warm_tools_cache(self) -> None:
        """Precalienta al arranque o periódicamente la caché de esquemas MCP desde `client_app.py`."""
        try:
            await self.list_available_tools(force_refresh=True)
        except Exception as exc:
            logger.debug("Tools cache warmup skipped: %s", exc)

    async def call_tool(
        self,
        name: str,
        arguments: Dict[str, Any],
        trace_id: Optional[str] = None,
    ) -> Dict[str, Any]:
        """
        Ejecuta una herramienta MCP por nombre vía HTTP (`/api/tools/call`) o `MCPServer` local.
        Parámetros: `name` de la herramienta, `arguments` JSON y `trace_id` propagado como `X-Correlation-Id`.
        Retorna diccionario normalizado `{"is_error": bool, "structured_content": Any, "text": str}`.
        """
        if self.server_url:
            try:
                timeout_val = float(os.getenv("MCP_TIMEOUT_SECONDS", str(settings.MCP_TIMEOUT_SECONDS)))
                headers = {"Content-Type": "application/json"}
                if trace_id:
                    headers["X-Correlation-Id"] = trace_id
                async with self._acquire_client(timeout=timeout_val) as client:
                    resp = await client.post(
                        f"{self.server_url}/api/tools/call",
                        json={"name": name, "arguments": arguments},
                        headers=headers,
                    )
                    if resp.status_code == 200:
                        return resp.json()
            except Exception as exc:
                logger.debug("MCP HTTP call failed for %s: %s", name, exc)

        if not self.server:
            return {
                "is_error": True,
                "structured_content": None,
                "text": f"Error executing tool '{name}': MCP server is unreachable or offline at {self.server_url}",
            }

        try:
            res = await self.server.call_tool(name, arguments)
            text_output = ""
            if res.content:
                text_output = "\n".join(
                    c.text for c in res.content if hasattr(c, "text") and c.text
                )

            return {
                "is_error": res.is_error,
                "structured_content": res.structured_content,
                "text": text_output,
            }
        except Exception as e:
            return {
                "is_error": True,
                "structured_content": None,
                "text": f"Error executing tool '{name}': {str(e)}",
            }
