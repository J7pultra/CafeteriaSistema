"""
Async HTTP API Client for communicating with the Spring Boot Coffee Enterprise Backend.
Handles ApiResponse<T> / PagedResponse<T> envelopes, X-Correlation-Id propagation,
organizational queries, and AI audit event recording.
"""

import logging
import os
import uuid
from typing import Any, Dict, List, Optional
import httpx
from mcp_service.config import settings

logger = logging.getLogger("mcp-api-client")

DEFAULT_COFFEE_CATALOG: List[Dict[str, Any]] = []
DEFAULT_ORDERS: List[Dict[str, Any]] = []


def unwrap_api_response(payload: Any) -> Any:
    """Extracts `data` from backend `ApiResponse<T>` envelope while keeping raw payload compatibility."""
    if isinstance(payload, dict) and "success" in payload and "data" in payload:
        return payload.get("data")
    return payload


def extract_paged_content(payload: Any) -> List[Dict[str, Any]]:
    """Extracts item list from either wrapped `ApiResponse<PagedResponse>` or raw list/page JSON."""
    data = unwrap_api_response(payload)
    if isinstance(data, dict) and isinstance(data.get("content"), list):
        return data["content"]
    if isinstance(data, list):
        return data
    return []


class BackendApiClient:
    """Client for Spring Boot REST API with offline resilience, JWT auth, and trace propagation."""

    def __init__(self, base_url: Optional[str] = None):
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
        self.headers = {"Content-Type": "application/json", "Accept": "application/json"}
        if settings.AUTH_TOKEN:
            self.headers["Authorization"] = f"Bearer {settings.AUTH_TOKEN}"

    def _build_headers(
        self,
        token: Optional[str] = None,
        trace_id: Optional[str] = None,
    ) -> Dict[str, str]:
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
        if self.token:
            return self.token
        try:
            admin_user = os.getenv("ADMIN_USERNAME", "admin")
            admin_pass = os.getenv("ADMIN_PASSWORD", "admin123")
            async with httpx.AsyncClient(timeout=5.0) as client:
                resp = await client.post(
                    f"{self.base_url}/api/v1/auth/login",
                    json={"username": admin_user, "password": admin_pass},
                    headers=self._build_headers(trace_id=trace_id),
                )
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    if isinstance(data, dict):
                        self.token = data.get("accessToken")
                        return self.token
        except Exception:
            pass
        return None

    async def get_all_products(self, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """Fetch all products from backend or fallback."""
        url = f"{self.base_url}/api/v1/products"
        headers = dict(self.headers)
        headers["X-Correlation-Id"] = (trace_id or uuid.uuid4().hex[:16]).strip()
        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(url, headers=headers, params={"page": 0, "size": 100})
                if resp.status_code == 200:
                    return extract_paged_content(resp.json())
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            return DEFAULT_COFFEE_CATALOG
        return []

    async def create_product(self, product_data: Dict[str, Any], trace_id: Optional[str] = None) -> Dict[str, Any]:
        """Create a new coffee product in the backend."""
        url = f"{self.base_url}/api/v1/products"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.post(url, json=product_data, headers=headers)
                if resp.status_code in (200, 201):
                    data = unwrap_api_response(resp.json())
                    return data if isinstance(data, dict) else dict(product_data)
        except Exception:
            pass

        if settings.ENABLE_MOCK_FALLBACK:
            mock_created = dict(product_data)
            mock_created["id"] = 999
            return mock_created

        raise RuntimeError("No se pudo conectar con el backend para registrar el producto.")

    async def get_product_by_sku(self, sku: str, trace_id: Optional[str] = None) -> Optional[Dict[str, Any]]:
        """Find product by SKU."""
        clean_sku = sku.strip().upper()
        url = f"{self.base_url}/api/v1/products/sku/{clean_sku}"
        headers = dict(self.headers)
        headers["X-Correlation-Id"] = (trace_id or uuid.uuid4().hex[:16]).strip()
        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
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
        """Find order by order number."""
        clean_num = order_number.strip().upper()
        url = f"{self.base_url}/api/v1/orders/number/{clean_num}"
        headers = dict(self.headers)
        headers["X-Correlation-Id"] = (trace_id or uuid.uuid4().hex[:16]).strip()
        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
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
        """Find customer orders by email from Spring Boot backend with ApiResponse unwrapping."""
        clean_email = email.strip().lower()
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        cust_id = None
        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(f"{self.base_url}/api/v1/customers/email/{clean_email}", headers=headers)
                if resp.status_code == 200:
                    cust_data = unwrap_api_response(resp.json())
                    if isinstance(cust_data, dict):
                        cust_id = cust_data.get("id")
        except Exception:
            pass

        if cust_id:
            try:
                async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                    resp = await client.get(
                        f"{self.base_url}/api/v1/orders/customer/{cust_id}",
                        headers=headers,
                        params={"page": 0, "size": 50},
                    )
                    if resp.status_code == 200:
                        items = extract_paged_content(resp.json())
                        if items:
                            return items
            except Exception:
                pass

        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(
                    f"{self.base_url}/api/v1/orders",
                    headers=headers,
                    params={"page": 0, "size": 100},
                )
                if resp.status_code == 200:
                    items = extract_paged_content(resp.json())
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
        """Update a product in the backend."""
        url = f"{self.base_url}/api/v1/products/{product_id}"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
            resp = await client.put(url, json=product_data, headers=headers)
            if resp.status_code == 200:
                data = unwrap_api_response(resp.json())
                return data if isinstance(data, dict) else {}
            raise RuntimeError(f"Error HTTP {resp.status_code} actualizando producto: {resp.text}")

    async def deactivate_product(self, product_id: int, trace_id: Optional[str] = None) -> bool:
        """Deactivate a product in the backend."""
        url = f"{self.base_url}/api/v1/products/{product_id}"
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
            resp = await client.delete(url, headers=headers)
            return resp.status_code in (200, 204)

    async def deactivate_all_products(self, trace_id: Optional[str] = None) -> int:
        """Deactivate all active products from backend database for catalog reset."""
        products = await self.get_all_products(trace_id=trace_id)
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        deactivated_count = 0
        async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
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
        """Fetch real-time dashboard metrics from Spring Boot backend."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
                resp = await client.get(f"{self.base_url}/api/v1/dashboard/metrics", headers=headers)
                if resp.status_code == 200:
                    data = unwrap_api_response(resp.json())
                    return data if isinstance(data, dict) else None
        except Exception:
            pass
        return None

    async def get_all_customers(self, trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
        """Fetch registered customers from Spring Boot backend."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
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
        """Fetch registered operational barista accounts for ADMIN organizational view."""
        token = await self._ensure_token(trace_id=trace_id)
        headers = self._build_headers(token=token, trace_id=trace_id)

        try:
            async with httpx.AsyncClient(timeout=settings.API_TIMEOUT_SECONDS) as client:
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
        Records critical AI/MCP tool execution or security block in backend `/api/v1/audit-logs/ai-tool`.
        Never raises to avoid breaking user chat flow if backend audit endpoint is unreachable.
        """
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
            async with httpx.AsyncClient(timeout=2.5) as client:
                resp = await client.post(
                    f"{self.base_url}/api/v1/audit-logs/ai-tool",
                    json=body,
                    headers=headers,
                )
                return resp.status_code in (200, 201)
        except Exception as exc:
            logger.debug("No se pudo persistir auditoría IA en backend (traceId=%s): %s", effective_trace, exc)
            return False


backend_client = BackendApiClient()
