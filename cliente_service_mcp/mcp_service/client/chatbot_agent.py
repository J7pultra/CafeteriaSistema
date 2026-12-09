"""
Agente conversacional empresarial de Sistema Café (`CoffeeChatbotAgent`).
Orquesta:
- Guardrails de seguridad (`RateLimiter`, `PromptShield`, sanitización DLP).
- Consultas paralelas previas al turno (memoria Redis DB 0, caché semántica DB 2 y versión DB 3).
- Ruta determinista Fast-Path (< 250 ms) para consultas frecuentes inequívocas.
- Poda dinámica de contexto + Gemini Streaming (`:streamGenerateContent?alt=sse`).
- Persistencia supervisada no bloqueante (memoria Redis/caché + auditoría IA en backend).
"""

import asyncio
from dataclasses import dataclass, field
import json
import logging
import time
import uuid
from typing import Any, AsyncIterator, Coroutine, Dict, List, Optional, Set

from mcp_service.api_client import backend_client
from mcp_service.client.fast_path import try_fast_path
from mcp_service.client.gemini_service import (
    acall_gemini,
    execute_gemini_agent_loop,
    execute_gemini_agent_stream,
    fetch_live_catalog_products,
)
from mcp_service.client.mcp_client import CoffeeMCPClient
from mcp_service.client.telemetry import RequestLatencyTrace, metrics_collector
from mcp_service.config import settings
from mcp_service.memory.pending_action_store import pending_action_store
from mcp_service.memory.redis_memory import conversation_memory
from mcp_service.memory.semantic_cache import is_cacheable_response, semantic_cache
from mcp_service.memory.tool_cache import tool_cache
from mcp_service.security.data_sanitizer import data_sanitizer
from mcp_service.security.prompt_shield import RiskLevel, prompt_shield
from mcp_service.security.rate_limiter import rate_limiter

logger = logging.getLogger("mcp-chatbot-agent")
_ORIGINAL_EXECUTE_GEMINI_LOOP = execute_gemini_agent_loop

CRITICAL_AI_TOOLS = frozenset({
    "create_coffee_product",
    "update_coffee_product",
    "deactivate_coffee_product",
    "request_catalog_reset",
    "confirm_catalog_reset",
    "update_order_status",
    "consultar_estructura_organizacional",
    "list_customers",
    "get_sales_metrics",
})


@dataclass
class ChatbotResponse:
    """Respuesta completa devuelta por `process_message` con acciones UI, herramientas, riesgo y telemetría."""
    reply: str
    tool_results: List[Dict[str, Any]] = field(default_factory=list)
    ui_actions: List[Dict[str, Any]] = field(default_factory=list)
    tool_used: Optional[str] = None
    tool_data: Optional[Dict[str, Any]] = None
    risk_level: RiskLevel = RiskLevel.SAFE
    risk_score: int = 0
    blocked_by_shield: bool = False
    audit_notes: List[str] = field(default_factory=list)
    trace_id: str = ""
    cache_status: str = "MISS"
    latency: Dict[str, Any] = field(default_factory=dict)


class _StreamingDLPBuffer:
    """
    Retiene únicamente el token parcial posterior al último espacio para impedir que secretos
    multitoken (JWT, URIs de BD, tarjetas) se fuguen fragmentados entre eventos SSE.
    """

    def __init__(self) -> None:
        """Inicializa el búfer de retención de frontera de palabra para sanitización DLP."""
        self._pending = ""

    def push(self, delta: str) -> str:
        """Emite palabras completas ya sanitizadas conservando la cola parcial hasta el próximo espacio."""
        self._pending += delta
        # Buscar el último espacio para liberar de inmediato las palabras cerradas
        last_ws = -1
        for i in range(len(self._pending) - 1, -1, -1):
            if self._pending[i] in (" ", "\n", "\t"):
                last_ws = i
                break
        if last_ws >= 0:
            ready = self._pending[: last_ws + 1]
            self._pending = self._pending[last_ws + 1 :]
            return data_sanitizer.sanitize_text(ready)
        # Límite de seguridad si llega un token continuo muy largo sin espacios
        if len(self._pending) > 160 and not any(
            sig in self._pending for sig in ("eyJ", "://", "$2", "password", "secret", "api_key")
        ):
            ready = self._pending[:-32]
            self._pending = self._pending[-32:]
            return data_sanitizer.sanitize_text(ready)
        return ""

    def flush(self) -> str:
        """Libera y sanitiza el remanente final al concluir el stream SSE."""
        if not self._pending:
            return ""
        tail = self._pending
        self._pending = ""
        return data_sanitizer.sanitize_text(tail)


class CoffeeChatbotAgent:
    """
    Copiloto inteligente para clientes, baristas y administración en Sistema Café.
    Orquesta seguridad Zero-Trust RBAC, caché multinivel Redis, Fast-Path, streaming con Gemini
    y auditoría asíncrona en segundo plano.
    """

    def __init__(self, mcp_client: Optional[CoffeeMCPClient] = None):
        """Inicializa el cliente MCP y el registro de tareas en segundo plano supervisadas."""
        self.client = mcp_client or CoffeeMCPClient()
        self._bg_tasks: Set[asyncio.Task[Any]] = set()

    def _schedule_background(self, coro: Coroutine[Any, Any, Any], label: str, trace_id: str) -> None:
        """Programa una corrutina supervisada manteniendo referencia fuerte hasta finalizar."""
        try:
            task = asyncio.create_task(coro)
        except RuntimeError:
            return
        self._bg_tasks.add(task)

        def _on_done(t: asyncio.Task[Any]) -> None:
            self._bg_tasks.discard(t)
            if t.cancelled():
                return
            exc = t.exception()
            if exc is not None:
                logger.warning("[traceId=%s] Background task '%s' failed: %s", trace_id, label, exc)

        task.add_done_callback(_on_done)

    async def drain_background_tasks(self, timeout: float = 5.0) -> None:
        """Espera a que concluyan las tareas asíncronas pendientes (cierre limpio y pruebas unitarias)."""
        if not self._bg_tasks:
            return
        pending = list(self._bg_tasks)
        await asyncio.wait(pending, timeout=timeout)

    async def _emit_audit_event(
        self,
        *,
        tool_name: str,
        client_id: str,
        user_role: Optional[str],
        risk_score: int,
        trace_id: str,
        blocked: bool,
        entity_name: str = "AiAgent",
        entity_id: str = "-",
        arguments_summary: str = "",
        result_summary: str = "",
        details: str = "",
    ) -> None:
        """Envía al backend Java el evento de auditoría de herramienta IA o bloqueo de seguridad."""
        recorder = getattr(backend_client, "record_ai_audit_event", None)
        if recorder is None:
            return
        try:
            await recorder(
                {
                    "toolName": tool_name,
                    "actorUsername": client_id,
                    "actorRole": user_role or "CUSTOMER",
                    "entityName": entity_name,
                    "entityId": entity_id,
                    "argumentsSummary": arguments_summary,
                    "resultSummary": result_summary,
                    "riskScore": risk_score,
                    "traceId": trace_id,
                    "blocked": blocked,
                    "details": details,
                },
                trace_id=trace_id,
            )
        except Exception as audit_err:
            logger.debug("[traceId=%s] Error enviando auditoría IA: %s", trace_id, audit_err)

    def _schedule_critical_audits(
        self,
        *,
        tool_results: List[Dict[str, Any]],
        tool_used: Optional[str],
        client_id: str,
        user_role: Optional[str],
        risk_score: int,
        trace_id: str,
        clean_input: str,
    ) -> None:
        """Programa auditoría inmutable para herramientas críticas (`CRITICAL_AI_TOOLS`) o denegaciones RBAC."""
        for tr in tool_results or []:
            t_name = str(tr.get("tool") or tool_used or "")
            t_error = tr.get("error")
            if t_name in CRITICAL_AI_TOOLS or t_error == "PERMISSION_DENIED":
                payload_summary = json.dumps(
                    data_sanitizer.sanitize_dict(tr.get("payload") or {}),
                    ensure_ascii=False,
                )[:350]
                self._schedule_background(
                    self._emit_audit_event(
                        tool_name=t_name,
                        client_id=client_id,
                        user_role=user_role,
                        risk_score=risk_score,
                        trace_id=trace_id,
                        blocked=(t_error == "PERMISSION_DENIED"),
                        entity_name=str(tr.get("entityName") or "AiTool"),
                        entity_id=str(tr.get("entityId") or "-"),
                        arguments_summary=data_sanitizer.sanitize_text(clean_input)[:250],
                        result_summary=payload_summary or ("PERMISSION_DENIED" if t_error else "SUCCESS"),
                        details=f"success={tr.get('success')} error={t_error or 'NONE'}",
                    ),
                    label=f"audit:{t_name}",
                    trace_id=trace_id,
                )

    def _schedule_post_turn_persistence(
        self,
        *,
        client_id: str,
        user_role: Optional[str],
        clean_input: str,
        sanitized_reply: str,
        tool_results: List[Dict[str, Any]],
        ui_actions: List[Dict[str, Any]],
        tool_used: Optional[str],
        sanitized_tool_data: Optional[Dict[str, Any]],
        blocked_by_shield: bool,
        catalog_version: str,
        current_cart: Optional[List[Dict[str, Any]]],
        history: List[Dict[str, str]],
        store_in_semantic_cache: bool,
        trace_id: str,
        voice_mode: bool = False,
    ) -> None:
        """Guarda de forma asíncrona el turno en memoria Redis DB 0 y opcionalmente en caché semántica DB 2."""
        self._schedule_background(
            conversation_memory.aadd_turn(client_id, clean_input, sanitized_reply),
            label="redis_db0_memory",
            trace_id=trace_id,
        )
        if store_in_semantic_cache and is_cacheable_response(
            user_message=clean_input,
            tool_used=tool_used,
            tool_results=tool_results,
            blocked_by_shield=blocked_by_shield,
            history=history,
        ):
            cache_payload = {
                "reply": sanitized_reply,
                "tool_results": tool_results,
                "ui_actions": ui_actions,
                "tool_used": tool_used,
                "tool_data": sanitized_tool_data,
            }
            self._schedule_background(
                semantic_cache.astore(
                    user_message=clean_input,
                    user_role=user_role,
                    catalog_version=catalog_version,
                    payload=cache_payload,
                    current_cart=current_cart,
                    history=history,
                    voice_mode=voice_mode,
                ),
                label="redis_db2_semantic_cache",
                trace_id=trace_id,
            )

    async def _fetch_catalog_cached(self, trace_id: str) -> List[Dict[str, Any]]:
        """Obtiene el catálogo activo priorizando snapshot caliente en Redis DB 3 (`tool_cache`)."""
        items, _, _ = await tool_cache.get_or_fetch_catalog(
            lambda: fetch_live_catalog_products(trace_id=trace_id)
        )
        return items

    async def process_message(
        self,
        user_message: str,
        client_id: str = "default_user",
        user_role: Optional[str] = None,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        trace_id: Optional[str] = None,
        user_claims: Optional[Dict[str, Any]] = None,
        auth_ms: float = 0.0,
        voice_mode: bool = False,
    ) -> ChatbotResponse:
        """
        Procesa un turno conversacional completo de forma segura: guardrails, caché multinivel Redis,
        Fast-Path determinista, ciclo agéntico Gemini podado y auditoría asíncrona no bloqueante.
        """
        t_start = time.perf_counter()
        effective_trace = (trace_id or uuid.uuid4().hex[:16]).strip()
        trace = RequestLatencyTrace(
            trace_id=effective_trace,
            role=user_role or "ROLE_CUSTOMER",
            auth_ms=auth_ms,
        )
        audit_notes: List[str] = []

        # 1. Rate Limiter + Prompt Shield
        t_sec0 = time.perf_counter()
        if not rate_limiter.is_allowed(client_id):
            trace.security_ms = (time.perf_counter() - t_sec0) * 1000.0
            trace.cache_status = "BLOCKED"
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            metrics_collector.record(trace)
            self._schedule_background(
                self._emit_audit_event(
                    tool_name="rate_limiter",
                    client_id=client_id,
                    user_role=user_role,
                    risk_score=30,
                    trace_id=effective_trace,
                    blocked=True,
                    entity_name="SecurityGuardrail",
                    arguments_summary=data_sanitizer.sanitize_text(user_message)[:200],
                    result_summary="RATE_LIMIT_EXCEEDED",
                    details="Rate limit threshold reached",
                ),
                label="audit:rate_limiter",
                trace_id=effective_trace,
            )
            await asyncio.sleep(0)
            return ChatbotResponse(
                reply="Has alcanzado el límite de consultas permitidas por minuto. Por favor, aguarda un momento antes de enviar otro mensaje.",
                risk_level=RiskLevel.SUSPICIOUS,
                risk_score=30,
                blocked_by_shield=True,
                audit_notes=["Rate limit threshold reached for client_id: " + client_id],
                trace_id=effective_trace,
                cache_status="BLOCKED",
                latency=trace.to_dict(),
            )

        decision = prompt_shield.analyze(user_message)
        trace.security_ms = (time.perf_counter() - t_sec0) * 1000.0
        if not decision.allowed:
            trace.cache_status = "BLOCKED"
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            metrics_collector.record(trace)
            self._schedule_background(
                self._emit_audit_event(
                    tool_name="prompt_shield",
                    client_id=client_id,
                    user_role=user_role,
                    risk_score=decision.risk_score,
                    trace_id=effective_trace,
                    blocked=True,
                    entity_name="SecurityGuardrail",
                    arguments_summary=data_sanitizer.sanitize_text(user_message)[:200],
                    result_summary=f"BLOCKED:{decision.risk_level.value}",
                    details="; ".join(decision.reasons)[:400],
                ),
                label="audit:prompt_shield",
                trace_id=effective_trace,
            )
            await asyncio.sleep(0)
            return ChatbotResponse(
                reply=decision.refusal_message,
                risk_level=decision.risk_level,
                risk_score=decision.risk_score,
                blocked_by_shield=True,
                audit_notes=decision.reasons,
                trace_id=effective_trace,
                cache_status="BLOCKED",
                latency=trace.to_dict(),
            )

        clean_input = decision.sanitized_input
        audit_notes.extend(decision.reasons)

        # 2. Parallel Pre-Turn Fetch: Redis DB 0 History + Coordinated Catalog Version
        max_msgs = max(2, settings.CHAT_HISTORY_MAX_TURNS * 2)
        t_cache0 = time.perf_counter()
        history, catalog_version = await asyncio.gather(
            conversation_memory.aget_history(client_id, max_messages=max_msgs),
            tool_cache.aget_catalog_version(),
        )

        # 3. Multi-Level Redis DB 2 Semantic / Normalized Cache Lookup
        cache_hit = await semantic_cache.alookup(
            user_message=clean_input,
            user_role=user_role,
            catalog_version=catalog_version,
            current_cart=current_cart,
            history=history,
            voice_mode=voice_mode,
        )
        trace.cache_lookup_ms = (time.perf_counter() - t_cache0) * 1000.0

        if cache_hit is not None:
            cached_payload, hit_type, _sim = cache_hit
            trace.cache_status = hit_type
            trace.domain = "CACHE"
            sanitized_reply = data_sanitizer.sanitize_text(str(cached_payload.get("reply") or ""))
            sanitized_tool_data = (
                data_sanitizer.sanitize_dict(cached_payload["tool_data"])
                if cached_payload.get("tool_data")
                else None
            )
            tool_results = cached_payload.get("tool_results") or []
            ui_actions = cached_payload.get("ui_actions") or []
            tool_used = cached_payload.get("tool_used")

            self._schedule_critical_audits(
                tool_results=tool_results,
                tool_used=tool_used,
                client_id=client_id,
                user_role=user_role,
                risk_score=decision.risk_score,
                trace_id=effective_trace,
                clean_input=clean_input,
            )
            self._schedule_post_turn_persistence(
                client_id=client_id,
                user_role=user_role,
                clean_input=clean_input,
                sanitized_reply=sanitized_reply,
                tool_results=tool_results,
                ui_actions=ui_actions,
                tool_used=tool_used,
                sanitized_tool_data=sanitized_tool_data,
                blocked_by_shield=False,
                catalog_version=catalog_version,
                current_cart=current_cart,
                history=history,
                store_in_semantic_cache=False,
                trace_id=effective_trace,
                voice_mode=voice_mode,
            )
            await asyncio.sleep(0)
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            trace.ttft_ms = trace.total_ms
            metrics_collector.record(trace)
            return ChatbotResponse(
                reply=sanitized_reply,
                tool_results=tool_results,
                ui_actions=ui_actions,
                tool_used=tool_used,
                tool_data=sanitized_tool_data,
                risk_level=decision.risk_level,
                risk_score=decision.risk_score,
                blocked_by_shield=False,
                audit_notes=audit_notes,
                trace_id=effective_trace,
                cache_status=hit_type,
                latency=trace.to_dict(),
            )

        # 4. Deterministic Fast-Path (< 250 ms) when Gemini is enabled and loop isn't monkeypatched
        loop_is_patched = execute_gemini_agent_loop is not _ORIGINAL_EXECUTE_GEMINI_LOOP
        fast_result = None
        if settings.FAST_PATH_ENABLED and bool(settings.GEMINI_API_KEY) and not loop_is_patched:
            t_fp0 = time.perf_counter()
            fast_result = await try_fast_path(
                user_prompt=clean_input,
                user_role=user_role,
                client_id=client_id,
                current_cart=current_cart,
                mcp_client=self.client,
                backend_client=backend_client,
                catalog_fetcher=lambda: self._fetch_catalog_cached(effective_trace),
                trace_id=effective_trace,
                user_claims=user_claims,
                has_history=bool(history),
                voice_mode=voice_mode,
            )
            trace.fast_path_ms = (time.perf_counter() - t_fp0) * 1000.0

        if fast_result is not None:
            trace.cache_status = "FAST_PATH"
            trace.domain = "FAST_PATH"
            reply = fast_result.reply
            tool_results = fast_result.tool_results
            ui_actions = fast_result.ui_actions
            tool_used = fast_result.tool_used
            tool_data = fast_result.tool_data
        else:
            # 5. Full Gemini Agentic Loop (Pruned Tools + Implicit Prefix Caching + Parallel MCP)
            telemetry_out: Dict[str, Any] = {}
            try:
                if loop_is_patched:
                    reply, tool_results, ui_actions, tool_used, tool_data = await execute_gemini_agent_loop(
                        user_prompt=clean_input,
                        user_role=user_role,
                        client_id=client_id,
                        conversation_history=history,
                        current_cart=current_cart,
                        mcp_client=self.client,
                        pending_action_store=pending_action_store,
                        backend_client=backend_client,
                        trace_id=effective_trace,
                    )
                else:
                    reply, tool_results, ui_actions, tool_used, tool_data = await execute_gemini_agent_loop(
                        user_prompt=clean_input,
                        user_role=user_role,
                        client_id=client_id,
                        conversation_history=history,
                        current_cart=current_cart,
                        mcp_client=self.client,
                        pending_action_store=pending_action_store,
                        backend_client=backend_client,
                        trace_id=effective_trace,
                        user_claims=user_claims,
                        telemetry_out=telemetry_out,
                        voice_mode=voice_mode,
                    )
            except Exception as loop_err:
                logger.error("[traceId=%s] Error executing Gemini agentic loop: %s", effective_trace, loop_err, exc_info=True)
                audit_notes.append(f"Gemini agent loop exception: {str(loop_err)}")
                reply = await acall_gemini(
                    user_prompt=clean_input,
                    user_role=user_role,
                    conversation_history=history,
                    current_cart=current_cart,
                ) or "Disculpa, en este momento el servicio de inteligencia artificial está procesando una alta demanda. ¿Podrías reiterar tu consulta?"
                tool_results = []
                ui_actions = []
                tool_used = None
                tool_data = None

            trace.cache_status = "MISS"
            trace.domain = str(telemetry_out.get("domain") or "GEMINI")
            trace.tools_sent_count = int(telemetry_out.get("tools_sent_count") or 0)
            trace.context_build_ms = float(telemetry_out.get("context_build_ms") or 0.0)
            trace.llm_phase1_total_ms = float(telemetry_out.get("llm_phase1_total_ms") or 0.0)
            trace.mcp_tools_ms = float(telemetry_out.get("mcp_tools_ms") or 0.0)
            trace.llm_phase2_total_ms = float(telemetry_out.get("llm_phase2_total_ms") or 0.0)
            trace.gemini_cached_tokens = int(telemetry_out.get("gemini_cached_tokens") or 0)
            trace.gemini_prompt_tokens = int(telemetry_out.get("gemini_prompt_tokens") or 0)

        # 6. DLP Sanitization
        sanitized_reply = data_sanitizer.sanitize_text(reply)
        sanitized_tool_data = data_sanitizer.sanitize_dict(tool_data) if tool_data else None

        # 7. Non-blocking background persistence (Audit Logs + Redis DB 0 + Redis DB 2)
        self._schedule_critical_audits(
            tool_results=tool_results,
            tool_used=tool_used,
            client_id=client_id,
            user_role=user_role,
            risk_score=decision.risk_score,
            trace_id=effective_trace,
            clean_input=clean_input,
        )
        self._schedule_post_turn_persistence(
            client_id=client_id,
            user_role=user_role,
            clean_input=clean_input,
            sanitized_reply=sanitized_reply,
            tool_results=tool_results,
            ui_actions=ui_actions,
            tool_used=tool_used,
            sanitized_tool_data=sanitized_tool_data,
            blocked_by_shield=False,
            catalog_version=catalog_version,
            current_cart=current_cart,
            history=history,
            store_in_semantic_cache=True,
            trace_id=effective_trace,
            voice_mode=voice_mode,
        )
        # Yield a single tick so non-blocking tasks start immediately without waiting for remote HTTP I/O
        await asyncio.sleep(0)

        trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
        trace.ttft_ms = trace.total_ms
        metrics_collector.record(trace)

        return ChatbotResponse(
            reply=sanitized_reply,
            tool_results=tool_results,
            ui_actions=ui_actions,
            tool_used=tool_used,
            tool_data=sanitized_tool_data,
            risk_level=decision.risk_level,
            risk_score=decision.risk_score,
            blocked_by_shield=False,
            audit_notes=audit_notes,
            trace_id=effective_trace,
            cache_status=trace.cache_status,
            latency=trace.to_dict(),
        )

    async def process_message_stream(
        self,
        user_message: str,
        client_id: str = "default_user",
        user_role: Optional[str] = None,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        trace_id: Optional[str] = None,
        user_claims: Optional[Dict[str, Any]] = None,
        auth_ms: float = 0.0,
        voice_mode: bool = False,
    ) -> AsyncIterator[Dict[str, Any]]:
        """
        Pipeline de streaming SSE de extremo a extremo emitiendo eventos tipados:
        `status` -> `ui_actions` -> `token` (progresivo) -> `metadata` -> `done`.
        """
        t_start = time.perf_counter()
        effective_trace = (trace_id or uuid.uuid4().hex[:16]).strip()
        trace = RequestLatencyTrace(
            trace_id=effective_trace,
            role=user_role or "ROLE_CUSTOMER",
            auth_ms=auth_ms,
        )
        audit_notes: List[str] = []

        # 1. Rate Limiter + Prompt Shield
        t_sec0 = time.perf_counter()
        if not rate_limiter.is_allowed(client_id):
            trace.security_ms = (time.perf_counter() - t_sec0) * 1000.0
            trace.cache_status = "BLOCKED"
            msg = "Has alcanzado el límite de consultas permitidas por minuto. Por favor, aguarda un momento antes de enviar otro mensaje."
            self._schedule_background(
                self._emit_audit_event(
                    tool_name="rate_limiter", client_id=client_id, user_role=user_role,
                    risk_score=30, trace_id=effective_trace, blocked=True,
                    entity_name="SecurityGuardrail", arguments_summary=data_sanitizer.sanitize_text(user_message)[:200],
                    result_summary="RATE_LIMIT_EXCEEDED", details="Rate limit threshold reached",
                ),
                label="audit:rate_limiter", trace_id=effective_trace,
            )
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            trace.ttft_ms = trace.total_ms
            metrics_collector.record(trace)
            yield {"event": "token", "data": {"delta": msg}}
            yield {"event": "metadata", "data": {
                "traceId": effective_trace, "riskLevel": "SUSPICIOUS", "riskScore": 30,
                "blockedByShield": True, "auditNotes": ["Rate limit exceeded"],
                "ui_actions": [], "tool_results": [], "cache_status": "BLOCKED",
                "ttft_ms": round(trace.ttft_ms, 2), "total_ms": round(trace.total_ms, 2),
                "latency": trace.to_dict(),
            }}
            yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}
            return

        decision = prompt_shield.analyze(user_message)
        trace.security_ms = (time.perf_counter() - t_sec0) * 1000.0
        if not decision.allowed:
            trace.cache_status = "BLOCKED"
            self._schedule_background(
                self._emit_audit_event(
                    tool_name="prompt_shield", client_id=client_id, user_role=user_role,
                    risk_score=decision.risk_score, trace_id=effective_trace, blocked=True,
                    entity_name="SecurityGuardrail", arguments_summary=data_sanitizer.sanitize_text(user_message)[:200],
                    result_summary=f"BLOCKED:{decision.risk_level.value}", details="; ".join(decision.reasons)[:400],
                ),
                label="audit:prompt_shield", trace_id=effective_trace,
            )
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            trace.ttft_ms = trace.total_ms
            metrics_collector.record(trace)
            yield {"event": "token", "data": {"delta": decision.refusal_message}}
            yield {"event": "metadata", "data": {
                "traceId": effective_trace, "riskLevel": decision.risk_level.name,
                "riskScore": decision.risk_score, "blockedByShield": True,
                "auditNotes": decision.reasons, "ui_actions": [], "tool_results": [],
                "cache_status": "BLOCKED", "ttft_ms": round(trace.ttft_ms, 2),
                "total_ms": round(trace.total_ms, 2), "latency": trace.to_dict(),
            }}
            yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}
            return

        clean_input = decision.sanitized_input
        audit_notes.extend(decision.reasons)

        # 2. Parallel Pre-Turn Fetch
        max_msgs = max(2, settings.CHAT_HISTORY_MAX_TURNS * 2)
        t_cache0 = time.perf_counter()
        history, catalog_version = await asyncio.gather(
            conversation_memory.aget_history(client_id, max_messages=max_msgs),
            tool_cache.aget_catalog_version(),
        )
        cache_hit = await semantic_cache.alookup(
            user_message=clean_input,
            user_role=user_role,
            catalog_version=catalog_version,
            current_cart=current_cart,
            history=history,
            voice_mode=voice_mode,
        )
        trace.cache_lookup_ms = (time.perf_counter() - t_cache0) * 1000.0

        if cache_hit is not None:
            cached_payload, hit_type, _sim = cache_hit
            trace.cache_status = hit_type
            trace.domain = "CACHE"
            sanitized_reply = data_sanitizer.sanitize_text(str(cached_payload.get("reply") or ""))
            sanitized_tool_data = (
                data_sanitizer.sanitize_dict(cached_payload["tool_data"])
                if cached_payload.get("tool_data")
                else None
            )
            tool_results = cached_payload.get("tool_results") or []
            ui_actions = cached_payload.get("ui_actions") or []
            tool_used = cached_payload.get("tool_used")

            yield {"event": "status", "data": {"stage": "cache_hit", "cache_status": hit_type}}
            if ui_actions:
                yield {"event": "ui_actions", "data": {"ui_actions": ui_actions}}
            trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            yield {"event": "token", "data": {"delta": sanitized_reply}}

            self._schedule_critical_audits(
                tool_results=tool_results, tool_used=tool_used, client_id=client_id,
                user_role=user_role, risk_score=decision.risk_score,
                trace_id=effective_trace, clean_input=clean_input,
            )
            self._schedule_post_turn_persistence(
                client_id=client_id, user_role=user_role, clean_input=clean_input,
                sanitized_reply=sanitized_reply, tool_results=tool_results, ui_actions=ui_actions,
                tool_used=tool_used, sanitized_tool_data=sanitized_tool_data,
                blocked_by_shield=False, catalog_version=catalog_version,
                current_cart=current_cart, history=history, store_in_semantic_cache=False,
                trace_id=effective_trace, voice_mode=voice_mode,
            )
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            metrics_collector.record(trace)
            yield {"event": "metadata", "data": {
                "traceId": effective_trace, "toolUsed": tool_used, "toolData": sanitized_tool_data,
                "tool_results": tool_results, "ui_actions": ui_actions,
                "riskLevel": decision.risk_level.name, "riskScore": decision.risk_score,
                "blockedByShield": False, "auditNotes": audit_notes,
                "cache_status": hit_type, "voice_mode": voice_mode,
                "ttft_ms": round(trace.ttft_ms, 2), "total_ms": round(trace.total_ms, 2),
                "latency": trace.to_dict(),
            }}
            yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}
            return

        # 3. Deterministic Fast-Path (strict 4s timeout guard)
        fast_result = None
        if settings.FAST_PATH_ENABLED and bool(settings.GEMINI_API_KEY):
            t_fp0 = time.perf_counter()
            try:
                fast_result = await asyncio.wait_for(
                    try_fast_path(
                        user_prompt=clean_input, user_role=user_role, client_id=client_id,
                        current_cart=current_cart, mcp_client=self.client, backend_client=backend_client,
                        catalog_fetcher=lambda: self._fetch_catalog_cached(effective_trace),
                        trace_id=effective_trace, user_claims=user_claims, has_history=bool(history),
                        voice_mode=voice_mode,
                    ),
                    timeout=4.0,
                )
            except asyncio.TimeoutError:
                logger.warning("[traceId=%s] Fast-Path timed out after 4.0s; falling through to Gemini stream.", effective_trace)
                fast_result = None
            trace.fast_path_ms = (time.perf_counter() - t_fp0) * 1000.0

        if fast_result is not None:
            trace.cache_status = "FAST_PATH"
            trace.domain = "FAST_PATH"
            sanitized_reply = data_sanitizer.sanitize_text(fast_result.reply)
            sanitized_tool_data = data_sanitizer.sanitize_dict(fast_result.tool_data) if fast_result.tool_data else None
            yield {"event": "status", "data": {"stage": "fast_path", "tool": fast_result.tool_used}}
            if fast_result.ui_actions:
                yield {"event": "ui_actions", "data": {"ui_actions": fast_result.ui_actions}}
            trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            yield {"event": "token", "data": {"delta": sanitized_reply}}

            self._schedule_critical_audits(
                tool_results=fast_result.tool_results, tool_used=fast_result.tool_used,
                client_id=client_id, user_role=user_role, risk_score=decision.risk_score,
                trace_id=effective_trace, clean_input=clean_input,
            )
            should_cache_fp = fast_result.tool_used != "clarify_incomplete_query"
            self._schedule_post_turn_persistence(
                client_id=client_id, user_role=user_role, clean_input=clean_input,
                sanitized_reply=sanitized_reply, tool_results=fast_result.tool_results,
                ui_actions=fast_result.ui_actions, tool_used=fast_result.tool_used,
                sanitized_tool_data=sanitized_tool_data, blocked_by_shield=False,
                catalog_version=catalog_version, current_cart=current_cart,
                history=history, store_in_semantic_cache=should_cache_fp, trace_id=effective_trace,
                voice_mode=voice_mode,
            )
            await asyncio.sleep(0)
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            metrics_collector.record(trace)
            yield {"event": "metadata", "data": {
                "traceId": effective_trace, "toolUsed": fast_result.tool_used,
                "toolData": sanitized_tool_data, "tool_results": fast_result.tool_results,
                "ui_actions": fast_result.ui_actions, "riskLevel": decision.risk_level.name,
                "riskScore": decision.risk_score, "blockedByShield": False,
                "auditNotes": audit_notes, "cache_status": "FAST_PATH", "voice_mode": voice_mode,
                "ttft_ms": round(trace.ttft_ms, 2), "total_ms": round(trace.total_ms, 2),
                "latency": trace.to_dict(),
            }}
            yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}
            return

        # 4. Real-Time Gemini Streaming (:streamGenerateContent?alt=sse) with strict watchdog & guaranteed close
        trace.cache_status = "MISS_STREAM"
        dlp_buffer = _StreamingDLPBuffer()
        first_token_emitted = False
        final_result: Dict[str, Any] = {}
        stream_timeout_s = max(25.0, min(35.0, float(getattr(settings, "GEMINI_TIMEOUT_SECONDS", 20.0)) + 15.0))
        stream_deadline = time.monotonic() + stream_timeout_s
        done_emitted = False
        cancelled = False

        agent_stream = execute_gemini_agent_stream(
            user_prompt=clean_input,
            user_role=user_role,
            client_id=client_id,
            conversation_history=history,
            mcp_client=self.client,
            pending_action_store=pending_action_store,
            backend_client=backend_client,
            current_cart=current_cart,
            trace_id=effective_trace,
            user_claims=user_claims,
            voice_mode=voice_mode,
        )
        stream_iter = agent_stream.__aiter__()
        try:
            try:
                while True:
                    remaining_budget = stream_deadline - time.monotonic()
                    if remaining_budget <= 0.1:
                        raise asyncio.TimeoutError("Chat stream deadline exceeded")
                    ev = await asyncio.wait_for(
                        stream_iter.__anext__(),
                        timeout=min(15.0, remaining_budget),
                    )
                    ev_type = ev.get("type")
                    if ev_type == "status":
                        yield {"event": "status", "data": ev}
                    elif ev_type == "ui_actions":
                        yield {"event": "ui_actions", "data": {"ui_actions": ev.get("ui_actions") or []}}
                    elif ev_type == "token":
                        ready = dlp_buffer.push(ev.get("delta", ""))
                        if ready:
                            if not first_token_emitted:
                                first_token_emitted = True
                                trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                            yield {"event": "token", "data": {"delta": ready}}
                    elif ev_type == "result":
                        final_result = ev
            except StopAsyncIteration:
                pass
            except asyncio.TimeoutError:
                logger.warning("[traceId=%s] Gemini stream timed out after %.1fs", effective_trace, stream_timeout_s)
                audit_notes.append("Stream timeout fallback triggered")
                if not first_token_emitted and not dlp_buffer._pending:
                    fallback_msg = "Lo siento, la respuesta tardó más de lo esperado. ¿Podrías repetir o detallar tu consulta?"
                    first_token_emitted = True
                    trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                    yield {"event": "token", "data": {"delta": fallback_msg}}
                    final_result = {"reply": fallback_msg, "tool_results": [], "ui_actions": [], "telemetry": {"domain": "TIMEOUT_FALLBACK"}}
            except (asyncio.CancelledError, GeneratorExit):
                cancelled = True
                raise
            except Exception as stream_exc:
                logger.error("[traceId=%s] Stream failure: %s", effective_trace, stream_exc, exc_info=True)
                audit_notes.append(f"Stream fallback: {stream_exc}")
                if not first_token_emitted and not dlp_buffer._pending:
                    fallback_msg = "Disculpa, ocurrió un inconveniente momentáneo procesando tu consulta. ¿Podrías intentarlo de nuevo?"
                    first_token_emitted = True
                    trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                    yield {"event": "token", "data": {"delta": fallback_msg}}
                    final_result = {"reply": fallback_msg, "tool_results": [], "ui_actions": [], "telemetry": {"domain": "ERROR_FALLBACK"}}

            tail = dlp_buffer.flush()
            if tail:
                if not first_token_emitted:
                    first_token_emitted = True
                    trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                yield {"event": "token", "data": {"delta": tail}}

            sanitized_reply = data_sanitizer.sanitize_text(str(final_result.get("reply") or ""))
            if not first_token_emitted and sanitized_reply:
                first_token_emitted = True
                trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                yield {"event": "token", "data": {"delta": sanitized_reply}}
            elif not first_token_emitted:
                safe_empty_fallback = "No pude generar una respuesta completa para esa consulta. ¿Podrías reformularla?"
                sanitized_reply = safe_empty_fallback
                first_token_emitted = True
                trace.ttft_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
                yield {"event": "token", "data": {"delta": safe_empty_fallback}}

            tool_results = final_result.get("tool_results") or []
            ui_actions = final_result.get("ui_actions") or []
            tool_used = final_result.get("tool_used")
            raw_tool_data = final_result.get("tool_data")
            sanitized_tool_data = data_sanitizer.sanitize_dict(raw_tool_data) if raw_tool_data else None
            telem = final_result.get("telemetry") or {}

            trace.domain = str(telem.get("domain") or "GEMINI")
            trace.tools_sent_count = int(telem.get("tools_sent_count") or 0)
            trace.context_build_ms = float(telem.get("context_build_ms") or 0.0)
            trace.llm_phase1_ttft_ms = float(telem.get("llm_phase1_ttft_ms") or 0.0)
            trace.llm_phase1_total_ms = float(telem.get("llm_phase1_total_ms") or 0.0)
            trace.mcp_tools_ms = float(telem.get("mcp_tools_ms") or 0.0)
            trace.llm_phase2_ttft_ms = float(telem.get("llm_phase2_ttft_ms") or 0.0)
            trace.llm_phase2_total_ms = float(telem.get("llm_phase2_total_ms") or 0.0)
            trace.gemini_cached_tokens = int(telem.get("gemini_cached_tokens") or 0)
            trace.gemini_prompt_tokens = int(telem.get("gemini_prompt_tokens") or 0)
            trace.total_ms = (time.perf_counter() - t_start) * 1000.0 + auth_ms
            if trace.ttft_ms == 0.0:
                trace.ttft_ms = trace.total_ms

            self._schedule_critical_audits(
                tool_results=tool_results, tool_used=tool_used, client_id=client_id,
                user_role=user_role, risk_score=decision.risk_score,
                trace_id=effective_trace, clean_input=clean_input,
            )
            should_store_sem = trace.domain not in ("TIMEOUT_FALLBACK", "ERROR_FALLBACK")
            self._schedule_post_turn_persistence(
                client_id=client_id, user_role=user_role, clean_input=clean_input,
                sanitized_reply=sanitized_reply, tool_results=tool_results, ui_actions=ui_actions,
                tool_used=tool_used, sanitized_tool_data=sanitized_tool_data,
                blocked_by_shield=False, catalog_version=catalog_version,
                current_cart=current_cart, history=history, store_in_semantic_cache=should_store_sem,
                trace_id=effective_trace, voice_mode=voice_mode,
            )
            await asyncio.sleep(0)
            metrics_collector.record(trace)

            yield {"event": "metadata", "data": {
                "traceId": effective_trace, "toolUsed": tool_used, "toolData": sanitized_tool_data,
                "tool_results": tool_results, "ui_actions": ui_actions,
                "riskLevel": decision.risk_level.name, "riskScore": decision.risk_score,
                "blockedByShield": False, "auditNotes": audit_notes,
                "cache_status": "MISS_STREAM", "voice_mode": voice_mode,
                "ttft_ms": round(trace.ttft_ms, 2), "total_ms": round(trace.total_ms, 2),
                "latency": trace.to_dict(),
            }}
            done_emitted = True
            yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}
        finally:
            try:
                if hasattr(agent_stream, "aclose"):
                    await agent_stream.aclose()
            except Exception:
                pass
            if not cancelled and not done_emitted:
                done_emitted = True
                yield {"event": "done", "data": {"status": "completed", "traceId": effective_trace}}


chatbot_agent = CoffeeChatbotAgent()
