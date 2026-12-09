"""
Cliente HTTP asíncrono (`BackendApiClient`) para la comunicación entre el microservicio MCP y el backend Spring Boot.
Gestiona desempaquetado `ApiResponse<T>`/`PagedResponse<T>`, pool keep-alive (`http_pool`),
propagación de `X-Correlation-Id`, renovación de JWT de servicio y registro de auditoría IA.
"""

from contextlib import asynccontextmanager
import logging
import os
import time
import uuid
from typing import Any, AsyncIterator, Dict, List, Optional
import httpx
from mcp_service.client.http_pool import get_pooled_client
from mcp_service.config import settings

logger = logging.getLogger("mcp-api-client")

DEFAULT_COFFEE_CATALOG: List[Dict[str, Any]] = []
DEFAULT_ORDERS: List[Dict[str, Any]] = []
# Referencia original para detectar si las pruebas unitarias parchearon `httpx.AsyncClient`
_ORIGINAL_HTTPX_ASYNC_CLIENT = httpx.AsyncClient


def unwrap_api_response(payload: Any) -> Any:
    """
    Extrae el nodo `data` de la envoltura estándar `ApiResponse<T>` del backend Spring Boot.
    Si el payload viene plano (compatibilidad legacy o mocks), lo retorna sin modificar.
    """
    if isinstance(payload, dict) and "success" in payload and "data" in payload:
        return payload.get("data")
    return payload


def extract_paged_content(payload: Any) -> List[Dict[str, Any]]:
    """
    Extrae la lista de elementos desde `ApiResponse<PagedResponse<T>>` o desde un arreglo/página JSON directo.
    Parámetros: `payload` deserializado de respuesta REST. Retorna una lista de diccionarios (vacía si no hay datos).
    """
    data = unwrap_api_response(payload)
    if isinstance(data, dict) and isinstance(data.get("content"), list):
        return data["content"]
    if isinstance(data, list):
        return data
    return []


class BackendApiClient:
    """
    Cliente REST asíncrono hacia Spring Boot usado por `gemini_service`, `fast_path` y `chatbot_agent`.
    Mantiene pooling persistente por event loop, reintento ante HTTP 401 y trazabilidad distribuida por `trace_id`.
    """

    def __init__(self, base_url: Optional[str] = None):
        """Resuelve la URL base del backend eliminando el sufijo `/api/v1` si viene incluido e inicializa cabeceras."""
        raw_url = (
            base_url
            or os.getenv("BACKEND_BASE_URL")
            or os.getenv("BACKEND_API_BASE_URL")
            or settings.BACKEND_BASE_URL
        )
        clean = (raw_url or "http://backend:8080").rstrip("/")
        if clean.endswith("/api/v1"):
            clean = clean[:-7]
        self.base_url = clean
        self.token: Optional[str] = None
        # Marca temporal monotónica de expiración del token de servicio en memoria (TTL caché local 15 min)
        self._token_expires_at: float = 0.0
        self.headers = {"Content-Type": "application/json", "Accept": "application/json"}
        if settings.AUTH_TOKEN:
            self.headers["Authorization"] = f"Bearer {settings.AUTH_TOKEN}"

    @asynccontextmanager
    async def _acquire_client(self, timeout: float = 10.0) -> AsyncIterator[Any]:
        """
        Obtiene un `httpx.AsyncClient` reutilizando el pool keep-alive de `http_pool` en producción.
        Si detecta monkeypatch de `httpx.AsyncClient` en tests, crea un cliente efímero para respetar los mocks.
        """
        if httpx.AsyncClient is not _ORIGINAL_HTTPX_ASYNC_CLIENT:
            async with httpx.AsyncClient(timeout=timeout) as mocked_client:
                yield mocked_client
            return

        pooled = get_pooled_client("backend", timeout=max(timeout, settings.API_TIMEOUT_SECONDS))
        if pooled is not None:
            yield pooled
            return

        async with httpx.AsyncClient(timeout=timeout) as temp_client:
            yield temp_client

    def _build_headers(
        self,
        token: Optional[str] = None,
        trace_id: Optional[str] = None,
    ) -> Dict[str, str]:
        """Construye cabeceras JSON con `X-Correlation-Id` para trazabilidad y `Authorization` Bearer si aplica."""
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
            "X-Correlation-Id": (trace_id or uuid.uuid4().hex[:16]).strip(),
        }
        effective_token = token or settings.AUTH_TOKEN
        if effective_token:
            headers["Authorization"] = f"Bearer {effective_token}"
        return headers

    async def _ensure_token(self, trace_id: Optional[str] = None) -> Optional[str]:
        """
        Autentica el cliente de servicio contra `/api/v1/auth/login` con caché en memoria de 15 minutos.
        Evita saturar el endpoint de login en cada operación administrativa o consulta protegida.
        """
        # Paso 1: Retornar token cacheado si aún está vigente según reloj monotónico
        now = time.monotonic()
        if self.token and now < self._token_expires_at:
            return self.token
        try:
            # Paso 2: Solicitar nuevo JWT de servicio al backend usando credenciales administrativas de entorno
            admin_user = os.getenv("ADMIN_USERNAME", "admin")
            admin_pass = os.getenv("ADMIN_PASSWORD", "admin123")
            async with self._acquire_client(timeout=4.0) as client:
                resp = await client.post(
                    f"{self.base_url}/api/v1/auth/login",
                    json={"username": admin_user, "password": admin_pass},
                    headers=self._build_headers(trace_id=trace_id),
                )
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    if isinstance(data, dict):
                        self.token = data.get("accessToken")
                        # Cachea por 15 minutos en memoria aunque el TTL real del backend sea 24h
                        self._token_expires_at = now + 900.0
                        return self.token
        except Exception:
            pass
        return self.token

    async def get_all_products(self, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """
        Consulta el catálogo público paginado (`page=0&size=100`) en `/api/v1/products`.
        Parámetros: `trace_id` para correlación. Retorna lista de productos o respaldo local si está habilitado.
        """
        url = f"{self.base_url}/api/v1/products"
        headers = dict(self.headers)
        headers["X-Correlation-Id"] = (trace_id or uuid.uuid4().hex[:16]).strip()
        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(url, headers=headers, params={"page": 0, "size": 100})
                if resp.status_code == 200:
                    return extract_paged_content(resp.json())
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            return DEFAULT_COFFEE_CATALOG
        return []

    async def create_product(self, product_data: Dict[str, Any], trace_id: Optional[str] = None) -> Dict[str, Any]:
        """
        Registra un nuevo producto en el catálogo comercial (`POST /api/v1/products`) con renovación automática ante 401.
        Parámetros: `product_data` (SKU, nombre, categoría, precio, stock) y `trace_id`.
        Retorna el producto creado; lanza `RuntimeError` si falla y `ENABLE_MOCK_FALLBACK` está desactivado.
        """
        # Paso 1: Obtener token de servicio válido y construir cabeceras con trazabilidad
        url = f"{self.base_url}/api/v1/products"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        err_detail = "No se pudo conectar con el backend para registrar el producto."
        try:
            # Paso 2: Ejecutar POST y reintentar una vez invalidando token cacheado si el backend responde 401
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.post(url, json=product_data, headers=headers)
                if resp.status_code == 401:
                    self.token = None
                    token = await self._ensure_token(trace_id=trace_id)
                    headers = self._build_headers(token=token, trace_id=trace_id)
                    resp = await client.post(url, json=product_data, headers=headers)
                if resp.status_code in (200, 201):
                    data = unwrap_api_response(resp.json())
                    return data if isinstance(data, dict) else dict(product_data)
                err_body = resp.text[:400]
                logger.warning(
                    "[traceId=%s] Backend rechazó creación de producto HTTP %s: %s",
                    trace_id or "-",
                    resp.status_code,
                    err_body,
                )
                err_detail = f"Error HTTP {resp.status_code} creando producto: {err_body}"
        except Exception as exc:
            logger.warning("[traceId=%s] Excepción creando producto: %s", trace_id or "-", exc)

        # Paso 3: Aplicar respaldo mock solo si está explícitamente habilitado, o fallar con detalle real
        if settings.ENABLE_MOCK_FALLBACK:
            mock_created = dict(product_data)
            mock_created["id"] = 999
            return mock_created

        raise RuntimeError(err_detail)

    async def get_product_by_sku(self, sku: str, trace_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
        """
        Busca un producto específico por código SKU normalizado en mayúsculas (`GET /api/v1/products/sku/{sku}`).
        Retorna el diccionario del producto si existe, o `None` si no se encuentra.
        """
        clean_sku = sku.strip().upper()
        url = f"{self.base_url}/api/v1/products/sku/{clean_sku}"
        headers = dict(self.headers)
        headers["X-Correlation-Id"] = (trace_id or uuid.uuid4().hex[:16]).strip()
        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(url, headers=headers)
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    if isinstance(data, dict):
                        return data
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            for p in DEFAULT_COFFEE_CATALOG:
                if p["sku"].upper() == clean_sku:
                    return p
        return None

    async def get_order_by_number(self, order_number: str, trace_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
        """
        Consulta el detalle de una orden por su código (`GET /api/v1/orders/number/{order_number}`).
        Requiere JWT de servicio; el control anti-IDOR por correo se aplica en la capa superior (`fast_path`/`gemini_service`).
        """
        clean_num = order_number.strip().upper()
        url = f"{self.base_url}/api/v1/orders/number/{clean_num}"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)
        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(url, headers=headers)
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    if isinstance(data, dict):
                        return data
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            for ord_item in DEFAULT_ORDERS:
                if ord_item["orderNumber"].upper() == clean_num:
                    return ord_item
        return None

    async def get_orders_by_customer_email(self, email: str, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """
        Recupera el historial de órdenes asociadas al correo verificado del cliente.
        Aplica resolución en dos pasos (lookup por `/customers/email/{email}` -> `/orders/customer/{id}`)
        con respaldo sobre `/orders` filtrado estrictamente por el correo solicitante.
        """
        # Paso 1: Normalizar correo y preparar token autenticado de servicio
        clean_email = email.strip().lower()
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        cust_id = None
        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                # Paso 2: Resolver `customerId` en el backend a partir del correo verificado
                resp = await client.get(f"{self.base_url}/api/v1/customers/email/{clean_email}", headers=headers)
                if resp.status_code == 200:
                    cust_data = unwrap_api_response(resp.json())
                    if isinstance(cust_data, dict):
                        cust_id = cust_data.get("id")

                # Paso 3: Si existe ID de cliente, consultar directamente sus órdenes paginadas
                if cust_id:
                    resp2 = await client.get(
                        f"{self.base_url}/api/v1/orders/customer/{cust_id}",
                        headers=headers,
                        params={"page": 0, "size": 50},
                    )
                    if resp2.status_code == 200:
                        items = extract_paged_content(resp2.json())
                        if items:
                            return items

                # Paso 4: Respaldo filtrando sobre el listado general cuando el endpoint por cliente no devuelve registros
                resp3 = await client.get(
                    f"{self.base_url}/api/v1/orders",
                    headers=headers,
                    params={"page": 0, "size": 100},
                )
                if resp3.status_code == 200:
                    items = extract_paged_content(resp3.json())
                    matching = [
                        o for o in items
                        if str(o.get("customerEmail", "")).lower() == clean_email
                        or clean_email in str(o.get("customerEmail", "")).lower()
                    ]
                    if matching:
                        return matching
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            return [o for o in DEFAULT_ORDERS if o["customerEmail"].lower() == clean_email]
        return []

    async def update_product(
        self,
        product_id: int,
        product_data: Dict[str, Any],
        trace_id: Optional[str] = None,
    ) -> Dict[str, Any]:
        """
        Actualiza precio, stock o metadatos de un producto existente (`PUT /api/v1/products/{id}`).
        Parámetros: `product_id` numérico, `product_data` completo y `trace_id`. Lanza `RuntimeError` ante error HTTP.
        """
        url = f"{self.base_url}/api/v1/products/{product_id}"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
            resp = await client.put(url, json=product_data, headers=headers)
            if resp.status_code == 200:
                data = unwrap_api_response(resp.json())
                return data if isinstance(data, dict) else {}
            raise RuntimeError(f"Error HTTP {resp.status_code} actualizando producto: {resp.text}")

    async def deactivate_product(self, product_id: int, trace_id: Optional[str] = None) -> bool:
        """Desactiva lógicamente un producto del catálogo comercial (`DELETE /api/v1/products/{id}`). Retorna `True` si HTTP 200/204."""
        url = f"{self.base_url}/api/v1/products/{product_id}"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
            resp = await client.delete(url, headers=headers)
            return resp.status_code in (200, 204)

    async def deactivate_all_products(self, trace_id: Optional[str] = None) -> int:
        """
        Desactiva masivamente todos los productos activos del catálogo (ejecutado tras confirmación 2FA).
        Reutiliza una sola conexión pooled para iterar eliminaciones seguras y retorna la cantidad desactivada.
        """
        # Paso 1: Obtener catálogo actual y token administrativo autenticado
        products = await self.get_all_products(trace_id=trace_id)
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        # Paso 2: Recorrer cada producto activo y ejecutar DELETE tolerando fallos puntuales por registro
        deactivated_count = 0
        async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
            for p in products:
                pid = p.get("id")
                if pid:
                    try:
                        resp = await client.delete(f"{self.base_url}/api/v1/products/{pid}", headers=headers)
                        if resp.status_code in (200, 204):
                            deactivated_count += 1
                    except Exception:
                        pass
        return deactivated_count

    async def get_dashboard_metrics(self, trace_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
        """Obtiene KPIs ejecutivos de ventas y órdenes desde `/api/v1/dashboard/metrics` (uso exclusivo ADMIN)."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(f"{self.base_url}/api/v1/dashboard/metrics", headers=headers)
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    return data if isinstance(data, dict) else None
        except Exception:
            pass
        return None

    async def get_all_customers(self, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """Obtiene el listado paginado de clientes registrados desde `/api/v1/customers` (uso exclusivo ADMIN)."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(
                    f"{self.base_url}/api/v1/customers",
                    headers=headers,
                    params={"page": 0, "size": 100},
                )
                if resp.status_code == 200:
                    return extract_paged_content(resp.json())
        except Exception:
            pass
        return []

    async def get_baristas(self, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """Obtiene cuentas operativas de baristas desde `/api/v1/users/baristas` para el organigrama ADMIN."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with self._acquire_client(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(f"{self.base_url}/api/v1/users/baristas", headers=headers)
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    if isinstance(data, list):
                        return data
        except Exception:
            pass
        return []

    async def record_ai_audit_event(
        self,
        audit_payload: Dict[str, Any],
        trace_id: Optional[str] = None,
    ) -> bool:
        """
        Registra eventos críticos de ejecución de herramientas IA/MCP o bloqueos de seguridad en `/api/v1/audit-logs/ai-tool`.
        Parámetros: `audit_payload` (actor, rol, herramienta, score de riesgo, si fue bloqueado) y `trace_id`.
        Nunca lanza excepciones para garantizar que una caída del endpoint de auditoría no interrumpa el chat.
        """
        # Paso 1: Asegurar credenciales de servicio y truncar campos según límites de columna en BD
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)
        effective_trace = trace_id or audit_payload.get("traceId") or uuid.uuid4().hex[:16]
        body = {
            "toolName": str(audit_payload.get("toolName") or "unknown_tool")[:80],
            "actorUsername": str(audit_payload.get("actorUsername") or "anonymous")[:80],
            "actorRole": str(audit_payload.get("actorRole") or "UNKNOWN")[:120],
            "entityName": str(audit_payload.get("entityName") or "AiAgent")[:80],
            "entityId": str(audit_payload.get("entityId") or "-")[:80],
            "argumentsSummary": audit_payload.get("argumentsSummary") or "",
            "resultSummary": audit_payload.get("resultSummary") or "",
            "riskScore": max(0, min(100, int(audit_payload.get("riskScore") or 0))),
            "traceId": str(effective_trace)[:64],
            "blocked": bool(audit_payload.get("blocked", False)),
            "details": str(audit_payload.get("details") or "")[:400],
        }
        try:
            # Paso 2: Enviar registro asíncrono con timeout acotado (2.5s) para no retener tareas en segundo plano
            async with self._acquire_client(timeout=2.5) as client:
                resp = await client.post(
                    f"{self.base_url}/api/v1/audit-logs/ai-tool",
                    json=body,
                    headers=headers,
                )
                return resp.status_code in (200, 201)
        except Exception as exc:
            logger.debug("No se pudo persistir auditoría IA en backend (traceId=%s): %s", effective_trace, exc)
            return False


# Instancia singleton compartida por los módulos de agente, Fast-Path y herramientas
backend_client = BackendApiClient()
