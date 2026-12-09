"""
Tests for End-to-End SSE Streaming (`POST /api/chat/stream`),
Parallel Read-Only MCP Tool Execution, Streaming DLP Redaction,
and Non-Blocking Background Audit Logging with X-Correlation-Id.
"""

import asyncio
from dataclasses import replace
import json
import time
from unittest.mock import AsyncMock, MagicMock, patch
import httpx
import pytest

from mcp_service.client.chatbot_agent import CoffeeChatbotAgent
from mcp_service.client.client_app import app
from mcp_service.client.gemini_service import execute_gemini_agent_loop
from mcp_service.config import settings


def _parse_sse_events(raw_text: str):
    events = []
    for block in raw_text.strip().split("\n\n"):
        ev_type = None
        data_line = None
        for line in block.splitlines():
            if line.startswith("event:"):
                ev_type = line[6:].strip()
            elif line.startswith("data:"):
                data_line = line[5:].strip()
        if ev_type and data_line:
            events.append((ev_type, json.loads(data_line)))
    return events


@pytest.mark.asyncio
async def test_sse_stream_endpoint_emits_typed_events_and_dlp_redaction():
    async def fake_gemini_stream(*_args, **_kwargs):
        yield {"type": "status", "stage": "executing_tools", "tools": ["search_catalog"]}
        yield {"type": "ui_actions", "ui_actions": [{"type": "TYPE_AND_SEARCH", "targetId": "catalog-search-input", "text": "latte"}]}
        # Split a JWT token across two delta chunks to verify Streaming DLP Buffer!
        yield {"type": "token", "delta": "Te muestro el Latte. Token: eyJhbGciOiJIUzI1NiJ9."}
        yield {"type": "token", "delta": "eyJzdWIiOiIxMjMifQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c listo."}
        yield {
            "type": "result",
            "reply": "Te muestro el Latte.",
            "tool_results": [{"tool": "search_catalog", "success": True, "payload": {"query": "latte"}}],
            "ui_actions": [{"type": "TYPE_AND_SEARCH", "targetId": "catalog-search-input", "text": "latte"}],
            "tool_used": "search_catalog",
            "tool_data": {"query": "latte"},
            "telemetry": {"domain": "CATALOG_SHOPPING", "tools_sent_count": 3, "llm_phase1_ttft_ms": 12.0},
        }

    fake_cfg = replace(settings, GEMINI_API_KEY="test-key", FAST_PATH_ENABLED=False)
    with patch("mcp_service.client.client_app.verify_and_extract_identity", return_value=("cust1", "ROLE_CUSTOMER", {})), \
         patch("mcp_service.client.chatbot_agent.settings", fake_cfg), \
         patch("mcp_service.client.fast_path.settings", fake_cfg), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.alookup", AsyncMock(return_value=None)), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.astore", AsyncMock(return_value=True)), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
         patch("mcp_service.client.chatbot_agent.execute_gemini_agent_stream", side_effect=fake_gemini_stream):

        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            resp = await client.post(
                "/api/chat/stream",
                json={"message": "Busca latte", "current_cart": []},
                headers={"Authorization": "Bearer valid", "X-Correlation-Id": "sse-trace-001"},
            )

        assert resp.status_code == 200
        assert "text/event-stream" in resp.headers.get("content-type", "")
        assert resp.headers.get("x-accel-buffering") == "no"
        assert resp.headers.get("x-correlation-id") == "sse-trace-001"

        events = _parse_sse_events(resp.text)
        ev_names = [e[0] for e in events]
        assert "ui_actions" in ev_names
        assert "token" in ev_names
        assert "metadata" in ev_names
        assert ev_names[-1] == "done"

        full_text = "".join(d["delta"] for t, d in events if t == "token")
        assert "eyJhbGciOiJIUzI1NiJ9" not in full_text
        assert "[REDACTED_JWT_TOKEN]" in full_text

        meta = next(d for t, d in events if t == "metadata")
        assert meta["traceId"] == "sse-trace-001"
        assert meta["toolUsed"] == "search_catalog"
        assert meta["ttft_ms"] >= 0


@pytest.mark.asyncio
async def test_parallel_readonly_mcp_tools_execute_concurrently():
    """
    3 read-only MCP tool calls each sleeping 150 ms MUST complete in ~160-240 ms,
    proving parallel asyncio.gather execution instead of >= 450 ms sequential execution.
    """
    fake_mcp = MagicMock()

    async def slow_mcp_call(name, arguments, trace_id=None):
        await asyncio.sleep(0.15)
        return {"is_error": False, "structured_content": {"tool": name, "ok": True}}

    fake_mcp.call_tool = AsyncMock(side_effect=slow_mcp_call)

    phase1_response = {
        "candidates": [{
            "content": {
                "parts": [
                    {"functionCall": {"name": "check_stock", "args": {"sku": "CAF-01"}}},
                    {"functionCall": {"name": "track_order", "args": {"order_number": "ORD-1"}}},
                    {"functionCall": {"name": "get_barista_recipe", "args": {"method": "V60", "grams": 18}}},
                ]
            }
        }],
        "usageMetadata": {"promptTokenCount": 500, "cachedContentTokenCount": 300},
    }
    phase2_response = {
        "candidates": [{"content": {"parts": [{"text": "Todo consultado en paralelo."}]}}],
        "usageMetadata": {"promptTokenCount": 550, "cachedContentTokenCount": 300},
    }

    fake_settings = MagicMock()
    fake_settings.GEMINI_API_KEY = "test-key"
    fake_settings.GEMINI_MODEL = "gemini-3.5-flash-lite"
    fake_settings.GEMINI_TIMEOUT_SECONDS = 10.0
    fake_settings.CHAT_HISTORY_MAX_TURNS = 6

    telemetry_out = {}
    with patch("mcp_service.client.gemini_service.settings", fake_settings), \
         patch("mcp_service.client.gemini_service.query_gemini_with_fallback", AsyncMock(side_effect=[phase1_response, phase2_response])), \
         patch("mcp_service.client.gemini_service.tool_cache.get_or_fetch_catalog", AsyncMock(return_value=([], "1:1", True))), \
         patch("mcp_service.client.gemini_service.tool_cache.aget_tool_result", AsyncMock(return_value=None)), \
         patch("mcp_service.client.gemini_service.tool_cache.aset_tool_result", AsyncMock()):

        t0 = time.perf_counter()
        reply, results, _, _, _ = await execute_gemini_agent_loop(
            user_prompt="Revisa stock CAF-01, orden ORD-1 y receta V60",
            user_role="ROLE_ADMIN",
            client_id="admin1",
            conversation_history=[],
            mcp_client=fake_mcp,
            pending_action_store=MagicMock(get_pending_action=MagicMock(return_value=None)),
            backend_client=MagicMock(),
            trace_id="parallel-3-tools",
            telemetry_out=telemetry_out,
        )
        elapsed_ms = (time.perf_counter() - t0) * 1000.0

    assert reply == "Todo consultado en paralelo."
    assert len(results) == 3
    assert elapsed_ms < 320.0, f"Expected parallel execution < 320 ms, got {elapsed_ms:.2f} ms"
    assert telemetry_out["mcp_tools_ms"] < 260.0
    assert telemetry_out["gemini_cached_tokens"] == 600


@pytest.mark.asyncio
async def test_background_audit_logging_is_non_blocking_and_propagates_trace_id():
    """
    A slow 200 ms backend audit POST must NOT block the user response,
    yet must complete asynchronously with the exact X-Correlation-Id.
    """
    recorded_traces = []

    async def slow_audit(payload, trace_id=None):
        await asyncio.sleep(0.20)
        recorded_traces.append((payload.get("toolName"), trace_id))
        return True

    loop_return = (
        "Organigrama listo.",
        [{"tool": "consultar_estructura_organizacional", "success": True, "payload": {"nivel_acceso": "ADMIN"}}],
        [],
        "consultar_estructura_organizacional",
        {"nivel_acceso": "ADMIN"},
    )

    agent = CoffeeChatbotAgent()
    with patch("mcp_service.client.chatbot_agent.backend_client.record_ai_audit_event", side_effect=slow_audit), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.alookup", AsyncMock(return_value=None)), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.astore", AsyncMock(return_value=True)), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
         patch("mcp_service.client.chatbot_agent.execute_gemini_agent_loop", AsyncMock(return_value=loop_return)):

        t0 = time.perf_counter()
        resp = await agent.process_message(
            "Muestra el organigrama",
            client_id="admin_bg",
            user_role="ROLE_ADMIN",
            trace_id="bg-audit-777",
        )
        response_ms = (time.perf_counter() - t0) * 1000.0

        # User did NOT wait 200 ms for audit persistence
        assert resp.reply == "Organigrama listo."
        assert response_ms < 100.0, f"Expected non-blocking response < 100 ms, got {response_ms:.2f} ms"

        # Now drain background tasks and confirm audit actually finished with traceId
        await agent.drain_background_tasks(timeout=2.0)
        assert ("consultar_estructura_organizacional", "bg-audit-777") in recorded_traces
