"""
Enterprise Coffee Chatbot Agent for Sistema Café.
Orchestrates AI conversational loop via Gemini Native Function Calling,
Enterprise Guardrails (Prompt Shield, Rate Limiting), DLP Sanitization,
Redis Context, X-Correlation-Id propagation, and Backend AI Audit Logging.
"""

from dataclasses import dataclass, field
import json
import logging
import uuid
from typing import Any, Dict, List, Optional
from mcp_service.api_client import backend_client
from mcp_service.client.mcp_client import CoffeeMCPClient
from mcp_service.client.gemini_service import execute_gemini_agent_loop, call_gemini
from mcp_service.memory.redis_memory import conversation_memory
from mcp_service.memory.pending_action_store import pending_action_store
from mcp_service.security.data_sanitizer import data_sanitizer
from mcp_service.security.prompt_shield import prompt_shield, RiskLevel
from mcp_service.security.rate_limiter import rate_limiter

logger = logging.getLogger("mcp-chatbot-agent")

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


class CoffeeChatbotAgent:
    """
    Intelligent Barista & Coffee Management Copilot.
    Orchestrates Gemini Function Calling with strict RBAC/PBAC filtering and auditing.
    """

    def __init__(self, mcp_client: Optional[CoffeeMCPClient] = None):
        self.client = mcp_client or CoffeeMCPClient()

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

    async def process_message(
        self,
        user_message: str,
        client_id: str = "default_user",
        user_role: Optional[str] = None,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        trace_id: Optional[str] = None,
    ) -> ChatbotResponse:
        """
        Process a user conversation turn safely through security layers, agentic loop, and audit persistence.
        """
        effective_trace = (trace_id or uuid.uuid4().hex[:16]).strip()
        audit_notes: List[str] = []

        # 1. Rate Limiter Check (Security Guardrail)
        if not rate_limiter.is_allowed(client_id):
            await self._emit_audit_event(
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
            )
            return ChatbotResponse(
                reply="Has alcanzado el límite de consultas permitidas por minuto. Por favor, aguarda un momento antes de enviar otro mensaje.",
                risk_level=RiskLevel.SUSPICIOUS,
                risk_score=30,
                blocked_by_shield=True,
                audit_notes=["Rate limit threshold reached for client_id: " + client_id],
                trace_id=effective_trace,
            )

        # 2. Prompt Injection & Jailbreak Defense Shield
        decision = prompt_shield.analyze(user_message)
        if not decision.allowed:
            await self._emit_audit_event(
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
            )
            return ChatbotResponse(
                reply=decision.refusal_message,
                risk_level=decision.risk_level,
                risk_score=decision.risk_score,
                blocked_by_shield=True,
                audit_notes=decision.reasons,
                trace_id=effective_trace,
            )

        clean_input = decision.sanitized_input
        audit_notes.extend(decision.reasons)

        # 3. Retrieve conversation history from Redis
        history = conversation_memory.get_history(client_id, max_messages=10)

        # 4. Native Agentic Loop
        try:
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
        except Exception as loop_err:
            logger.error("[traceId=%s] Error executing Gemini agentic loop: %s", effective_trace, loop_err, exc_info=True)
            audit_notes.append(f"Gemini agent loop exception: {str(loop_err)}")
            reply = call_gemini(
                user_prompt=clean_input,
                user_role=user_role,
                conversation_history=history,
                current_cart=current_cart,
            ) or "Disculpa, en este momento el servicio de inteligencia artificial está procesando una alta demanda. ¿Podrías reiterar tu consulta?"
            tool_results = []
            ui_actions = []
            tool_used = None
            tool_data = None

        # 5. Audit critical AI tool executions or permission denials
        for tr in tool_results or []:
            t_name = str(tr.get("tool") or tool_used or "")
            t_error = tr.get("error")
            if t_name in CRITICAL_AI_TOOLS or t_error == "PERMISSION_DENIED":
                payload_summary = json.dumps(data_sanitizer.sanitize_dict(tr.get("payload") or {}), ensure_ascii=False)[:350]
                await self._emit_audit_event(
                    tool_name=t_name,
                    client_id=client_id,
                    user_role=user_role,
                    risk_score=decision.risk_score,
                    trace_id=effective_trace,
                    blocked=(t_error == "PERMISSION_DENIED"),
                    entity_name=str(tr.get("entityName") or "AiTool"),
                    entity_id=str(tr.get("entityId") or "-"),
                    arguments_summary=data_sanitizer.sanitize_text(clean_input)[:250],
                    result_summary=payload_summary or ("PERMISSION_DENIED" if t_error else "SUCCESS"),
                    details=f"success={tr.get('success')} error={t_error or 'NONE'}",
                )

        # 6. Sanitize reply through DLP
        sanitized_reply = data_sanitizer.sanitize_text(reply)
        sanitized_tool_data = data_sanitizer.sanitize_dict(tool_data) if tool_data else None

        # 7. Persist turn in Redis conversation memory
        conversation_memory.add_turn(client_id, clean_input, sanitized_reply)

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
        )


chatbot_agent = CoffeeChatbotAgent()
