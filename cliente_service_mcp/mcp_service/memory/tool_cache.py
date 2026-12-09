"""
Caché de dos niveles (L1 LRU en proceso + L2 Redis DB 3) para snapshots del catálogo y herramientas MCP de solo lectura.
Coordina invalidación inmediata mediante versión combinada `db0_ver:db3_ver` con `redis_memory.py`,
y provee datos compactos y particionados por rol a `chatbot_agent`, `fast_path`, `gemini_service` y `client_app`.
"""

import asyncio
from collections import OrderedDict
import hashlib
import json
import logging
import os
import time
from typing import Any, Callable, Coroutine, Dict, List, Optional, Tuple

from mcp_service.config import settings
from mcp_service.memory.redis_memory import conversation_memory

try:
    import redis
except ImportError:
    redis = None

logger = logging.getLogger("mcp-tool-cache")

CATALOG_SNAPSHOT_KEY = "coffee:catalog:snapshot"
CATALOG_VERSION_KEY = "coffee:catalog:version"
BARISTAS_SNAPSHOT_KEY = "coffee:staff:baristas"
RO_TOOL_PREFIX = "coffee:tool:ro:"


class _LocalLRUCache:
    """
    Micro-caché LRU acotada (`maxsize=256`) con TTL por entrada para memoria L1 en proceso.
    Reduce latencia de red a Redis en ráfagas y actúa como respaldo transparente si Redis DB 3 cae.
    """

    def __init__(self, maxsize: int = 256):
        """Inicializa el diccionario ordenado con capacidad máxima `maxsize`."""
        self.maxsize = maxsize
        self._store: OrderedDict[str, Tuple[float, Any]] = OrderedDict()

    def get(self, key: str) -> Optional[Any]:
        """Retorna el valor si existe y no expiró su TTL monotónico, promoviéndolo al final (LRU)."""
        item = self._store.get(key)
        if item is None:
            return None
        expires_at, val = item
        if time.monotonic() > expires_at:
            self._store.pop(key, None)
            return None
        self._store.move_to_end(key)
        return val

    def set(self, key: str, value: Any, ttl_seconds: int) -> None:
        """Inserta o actualiza `key` con TTL mínimo de 1s y expulsa la entrada menos usada si supera `maxsize`."""
        if key in self._store:
            self._store.move_to_end(key)
        self._store[key] = (time.monotonic() + max(1, ttl_seconds), value)
        while len(self._store) > self.maxsize:
            self._store.popitem(last=False)

    def delete(self, key: str) -> None:
        """Elimina una clave puntual de la caché local L1."""
        self._store.pop(key, None)

    def clear_prefix(self, prefix: str) -> None:
        """Invalida en bloque todas las entradas L1 que inicien con `prefix` (ej. herramientas de catálogo)."""
        for k in [k for k in self._store.keys() if k.startswith(prefix)]:
            self._store.pop(k, None)

    def clear(self) -> None:
        """Vacía por completo la caché local L1."""
        self._store.clear()


class ToolAndCatalogCache:
    """
    Orquestador de caché L1/L2 (Redis DB 3) para catálogo compactado y herramientas de solo lectura no personales.
    Garantiza particionamiento estricto por `role_scope` para impedir que una vista ADMIN se sirva a un CUSTOMER.
    """

    def __init__(
        self,
        redis_host: Optional[str] = None,
        redis_port: Optional[int] = None,
        redis_client: Optional[Any] = None,
    ):
        """Configura conexión a Redis DB 3, caché L1 y memoización local de versión de catálogo."""
        self.host = redis_host or settings.REDIS_HOST
        self.port = redis_port or settings.REDIS_PORT
        self._client = redis_client
        self._connect_attempted_at: float = 0.0
        self._l1 = _LocalLRUCache(maxsize=256)
        self._local_version: int = 1
        self._version_l1_ts: float = 0.0
        self._version_l1_val: str = "0:1"

    def _get_redis(self) -> Optional[Any]:
        """Obtiene cliente Redis DB 3 reutilizable respetando cooldown de 15s ante desconexión."""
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
                    decode_responses=True,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
            else:
                pool = redis.ConnectionPool(
                    host=self.host,
                    port=self.port,
                    db=3,
                    decode_responses=True,
                    max_connections=32,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
                r = redis.Redis(connection_pool=pool)
            r.ping()
            self._client = r
            logger.info("Redis Tool & Catalog Cache (DB 3) connected to %s:%s", self.host, self.port)
            return self._client
        except Exception as exc:
            logger.warning("Redis DB 3 unreachable (%s). Using local LRU fallback.", exc)
            return None

    def get_catalog_version(self, force_refresh: bool = False) -> str:
        """
        Retorna la versión coordinada `db0_ver:db3_ver` combinando mutaciones del backend Spring Boot (DB 0)
        y mutaciones de herramientas IA (DB 3). Memoiza 2s en L1 salvo `force_refresh=True` para evitar pings redundantes.
        """
        now = time.monotonic()
        if not force_refresh and (now - self._version_l1_ts) < 2.0:
            return self._version_l1_val

        db3_ver = str(self._local_version)
        r = self._get_redis()
        if r:
            try:
                raw = r.get(CATALOG_VERSION_KEY)
                if raw is None:
                    r.setnx(CATALOG_VERSION_KEY, "1")
                    db3_ver = "1"
                else:
                    db3_ver = str(raw)
            except Exception:
                pass

        db0_ver = conversation_memory.get_shared_catalog_version()
        combined = f"{db0_ver}:{db3_ver}"
        self._version_l1_val = combined
        self._version_l1_ts = now
        return combined

    async def aget_catalog_version(self, force_refresh: bool = False) -> str:
        """Wrapper asíncrono sin bloqueo para obtener `catalog_version` en el pre-fetch paralelo del turno."""
        return await asyncio.to_thread(self.get_catalog_version, force_refresh)

    def bump_catalog_version(self) -> str:
        """
        Invalida el snapshot de catálogo y herramientas derivadas al ejecutar una mutación (crear/editar/desactivar/resetear).
        Incrementa atómicamente `coffee:catalog:version` en Redis DB 3 y limpia L1 para evitar lecturas obsoletas.
        """
        self._local_version += 1
        self._l1.delete(CATALOG_SNAPSHOT_KEY)
        self._l1.clear_prefix(f"{RO_TOOL_PREFIX}get_low_stock")
        self._l1.clear_prefix(f"{RO_TOOL_PREFIX}listar_productos")
        self._version_l1_ts = 0.0

        r = self._get_redis()
        if r:
            try:
                pipe = r.pipeline()
                pipe.incr(CATALOG_VERSION_KEY)
                pipe.delete(CATALOG_SNAPSHOT_KEY)
                res = pipe.execute()
                new_db3 = str(res[0]) if res else str(self._local_version)
                db0_ver = conversation_memory.get_shared_catalog_version()
                self._version_l1_val = f"{db0_ver}:{new_db3}"
                self._version_l1_ts = time.monotonic()
                return self._version_l1_val
            except Exception as exc:
                logger.debug("Error bumping catalog version in DB 3: %s", exc)

        self._version_l1_val = f"0:{self._local_version}"
        self._version_l1_ts = time.monotonic()
        return self._version_l1_val

    @staticmethod
    def _compact_product(p: Dict[str, Any]) -> Dict[str, Any]:
        """Normaliza y compacta los campos del producto (recortando descripción a 160 chars) manteniendo alias compatibles."""
        pid = p.get("id")
        name = p.get("name") or p.get("nombre") or ""
        price = float(p.get("price") or p.get("precio") or p.get("unitPrice") or 0.0)
        stock = int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0))
        sku = p.get("sku") or ""
        cat = p.get("category") or "BEBIDAS_CALIENTES"
        desc = (p.get("description") or "").strip()
        if len(desc) > 160:
            desc = desc[:157] + "..."
        return {
            "id": pid,
            "name": name,
            "price": price,
            "unitPrice": price,
            "stockQuantity": stock,
            "stock": stock,
            "sku": sku,
            "category": cat,
            "description": desc,
            "flavorNotes": p.get("flavorNotes") or "",
            "imageUrl": p.get("imageUrl") or "",
            "active": bool(p.get("active", True)),
        }

    def get_cached_catalog_snapshot(self) -> Optional[Tuple[List[Dict[str, Any]], str]]:
        """
        Lee el snapshot de catálogo desde L1 o Redis DB 3 verificando estrictamente coincidencia de versión.
        Retorna `(items, version)` solo si la versión coincide; `None` si hay miss o versión desactualizada.
        """
        current_ver = self.get_catalog_version()
        l1_val = self._l1.get(CATALOG_SNAPSHOT_KEY)
        if isinstance(l1_val, dict) and l1_val.get("version") == current_ver:
            return l1_val.get("items", []), current_ver

        r = self._get_redis()
        if r:
            try:
                raw = r.get(CATALOG_SNAPSHOT_KEY)
                if raw:
                    parsed = json.loads(raw)
                    if isinstance(parsed, dict) and parsed.get("version") == current_ver:
                        items = parsed.get("items", [])
                        self._l1.set(CATALOG_SNAPSHOT_KEY, parsed, ttl_seconds=min(15, settings.CATALOG_CACHE_TTL_SECONDS))
                        return items, current_ver
            except Exception as exc:
                logger.debug("Redis DB 3 catalog read error: %s", exc)
        return None

    def set_cached_catalog_snapshot(self, products: List[Dict[str, Any]]) -> Tuple[List[Dict[str, Any]], str]:
        """Compacta y almacena el snapshot de catálogo en L1 (máx 15s) y Redis DB 3 (TTL configurado, por defecto 60s)."""
        compact = [self._compact_product(p) for p in (products or []) if isinstance(p, dict)]
        ver = self.get_catalog_version(force_refresh=True)
        payload = {"version": ver, "items": compact, "ts": int(time.time())}
        ttl = max(5, settings.CATALOG_CACHE_TTL_SECONDS)
        self._l1.set(CATALOG_SNAPSHOT_KEY, payload, ttl_seconds=min(15, ttl))

        r = self._get_redis()
        if r:
            try:
                r.set(CATALOG_SNAPSHOT_KEY, json.dumps(payload, ensure_ascii=False), ex=ttl)
            except Exception as exc:
                logger.debug("Redis DB 3 catalog write error: %s", exc)
        return compact, ver

    async def get_or_fetch_catalog(
        self,
        fetcher: Callable[[], Coroutine[Any, Any, List[Dict[str, Any]]]],
    ) -> Tuple[List[Dict[str, Any]], str, bool]:
        """
        Patrón Cache-Aside asíncrono para el catálogo de productos.
        Parámetros: `fetcher` corrutina invocada solo ante miss. Retorna `(compact_products, catalog_version, from_cache)`.
        """
        cached = await asyncio.to_thread(self.get_cached_catalog_snapshot)
        if cached is not None:
            items, ver = cached
            return items, ver, True

        fresh = await fetcher()
        compact, ver = await asyncio.to_thread(self.set_cached_catalog_snapshot, fresh)
        return compact, ver, False

    @staticmethod
    def _build_tool_key(tool_name: str, role_scope: str, args: Dict[str, Any], catalog_ver: Optional[str] = None) -> str:
        """Genera llave determinista particionada por `tool_name`, `role_scope`, versión opcional y hash SHA-256 de argumentos."""
        norm_role = (role_scope or "PUBLIC").strip().upper()
        args_canon = json.dumps(args or {}, sort_keys=True, ensure_ascii=False)
        args_hash = hashlib.sha256(args_canon.encode("utf-8")).hexdigest()[:16]
        ver_part = f":{catalog_ver}" if catalog_ver else ""
        return f"{RO_TOOL_PREFIX}{tool_name}:{norm_role}{ver_part}:{args_hash}"

    def get_tool_result(
        self,
        tool_name: str,
        role_scope: str = "PUBLIC",
        args: Optional[Dict[str, Any]] = None,
        catalog_ver: Optional[str] = None,
    ) -> Optional[Any]:
        """Consulta el resultado cacheado de una herramienta de solo lectura en L1 y luego en Redis DB 3 (promoviendo a L1)."""
        key = self._build_tool_key(tool_name, role_scope, args or {}, catalog_ver)
        l1_hit = self._l1.get(key)
        if l1_hit is not None:
            return l1_hit

        r = self._get_redis()
        if r:
            try:
                raw = r.get(key)
                if raw is not None:
                    parsed = json.loads(raw)
                    self._l1.set(key, parsed, ttl_seconds=15)
                    return parsed
            except Exception as exc:
                logger.debug("Redis DB 3 tool get error (%s): %s", tool_name, exc)
        return None

    def set_tool_result(
        self,
        tool_name: str,
        value: Any,
        ttl_seconds: int = 120,
        role_scope: str = "PUBLIC",
        args: Optional[Dict[str, Any]] = None,
        catalog_ver: Optional[str] = None,
    ) -> None:
        """Almacena la salida de una herramienta no personal en L1 (máx 30s) y Redis DB 3 particionada por rol."""
        key = self._build_tool_key(tool_name, role_scope, args or {}, catalog_ver)
        self._l1.set(key, value, ttl_seconds=min(30, ttl_seconds))

        r = self._get_redis()
        if r:
            try:
                r.set(key, json.dumps(value, ensure_ascii=False), ex=max(5, ttl_seconds))
            except Exception as exc:
                logger.debug("Redis DB 3 tool set error (%s): %s", tool_name, exc)

    async def aget_tool_result(
        self,
        tool_name: str,
        role_scope: str = "PUBLIC",
        args: Optional[Dict[str, Any]] = None,
        catalog_ver: Optional[str] = None,
    ) -> Optional[Any]:
        """Wrapper asíncrono sin bloqueo para lectura de caché de herramientas en Redis DB 3."""
        return await asyncio.to_thread(self.get_tool_result, tool_name, role_scope, args, catalog_ver)

    async def aset_tool_result(
        self,
        tool_name: str,
        value: Any,
        ttl_seconds: int = 120,
        role_scope: str = "PUBLIC",
        args: Optional[Dict[str, Any]] = None,
        catalog_ver: Optional[str] = None,
    ) -> None:
        """Wrapper asíncrono sin bloqueo para escritura de caché de herramientas en Redis DB 3."""
        await asyncio.to_thread(self.set_tool_result, tool_name, value, ttl_seconds, role_scope, args, catalog_ver)

    def clear_all(self) -> None:
        """Limpia L1 y ejecuta `flushdb` en Redis DB 3 (pensado para aislamiento limpio en suite de pruebas)."""
        self._l1.clear()
        self._version_l1_ts = 0.0
        r = self._get_redis()
        if r:
            try:
                r.flushdb()
            except Exception:
                pass


# Singleton global para catálogo y herramientas de solo lectura
tool_cache = ToolAndCatalogCache()
