"""
Latency Benchmarks Suite for Sistema Café AI Pipeline.
Validates strict performance SLAs across all 3 operational paths:
  1. Cache Hit (Redis DB 2 / L2): < 50 ms (p50 & p95)
  2. Fast-Path with MCP Tool: < 250 ms (p50 & p95)
  3. Complex Gemini Streaming Turn: TTFT < 1000 ms
"""

import asyncio
from dataclasses import replace
import math
import time
from unittest.mock import AsyncMock, MagicMock, patch
import httpx
import jwt
import pytest

from mcp_service.client.client_app import app
from mcp_service.config import settings
from mcp_service.memory.semantic_cache import SemanticResponseCache
from mcp_service.memory.tool_cache import ToolAndCatalogCache
from mcp_service.security.jwt_auth import get_jwt_signing_key


def _pct(sorted_vals, p):
    if not sorted_vals:
        return 0.0
    idx = (len(sorted_vals) - 1) * (p / 100.0)
    lo, hi = math.floor(idx), math.ceil(idx)
    if lo == hi:
        return sorted_vals[lo]
    return sorted_vals[lo] * (1.0 - (idx - lo)) + sorted_vals[hi] * (idx - lo)


@pytest.mark.asyncio
async def test_latency_benchmarks_all_three_scenarios():
    key = get_jwt_signing_key()
    tok_cust = jwt.encode(
        {"sub": "bench_user", "roles": ["ROLE_CUSTOMER"], "exp": int(time.time()) + 3600},
        key,
        algorithm="HS256",
    )
    tok_bar = jwt.encode(
        {"sub": "bench_barista", "roles": ["ROLE_BARISTA"], "exp": int(time.time()) + 3600},
        key,
        algorithm="HS256",
    )

    sem_cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997)
    sem_cache._connect_attempted_at = time.monotonic()
    t_cache = ToolAndCatalogCache(redis_host="127.0.0.1", redis_port=59997)
    t_cache._connect_attempted_at = time.monotonic()

    # Pre-seed DB 2 cache entry for Cache Hit benchmark
    sem_cache.store(
        user_message="¿Cuál es el horario de atención?",
        user_role="ROLE_CUSTOMER",
        catalog_version="0:1",
        payload={
            "reply": "Atendemos de lunes a viernes de 07:00 a 20:30.",
            "tool_results": [{"tool": "consultar_info_negocio", "success": True}],
            "ui_actions": [],
            "tool_used": "consultar_info_negocio",
            "tool_data": {"tema": "horarios"},
        },
    )

    fast_mcp = MagicMock()

    async def fast_tool_call(name, arguments, trace_id=None):
        await asyncio.sleep(0.015)  # Realistic 15 ms local MCP RPC hop
        return {
            "is_error": False,
            "structured_content": {
                "method": "Hario V60",
                "waterVolumeMl": 270.0,
                "waterTemperatureCelsius": 92,
                "brewRatio": "1:15",
                "grindProfile": "Media",
                "steps": ["0:00 Bloom 45ml", "0:45 Vertido hasta 270ml"],
            },
        }

    fast_mcp.call_tool = AsyncMock(side_effect=fast_tool_call)

    async def realistic_gemini_sse(*_args, **_kwargs):
        await asyncio.sleep(0.18)  # Realistic first-token arrival well under 1000 ms
        yield {"type": "token", "delta": "Te recomiendo el Americano Especial "}
        await asyncio.sleep(0.03)
        yield {"type": "token", "delta": "por su perfil balanceado."}
        yield {
            "type": "result",
            "reply": "Te recomiendo el Americano Especial por su perfil balanceado.",
            "tool_results": [],
            "ui_actions": [],
            "tool_used": None,
            "tool_data": None,
            "telemetry": {"domain": "CATALOG_SHOPPING", "tools_sent_count": 3, "llm_phase1_ttft_ms": 180.0},
        }

    fake_cfg = replace(settings, GEMINI_API_KEY="bench-key", FAST_PATH_ENABLED=True)
    with patch("mcp_service.client.chatbot_agent.semantic_cache", sem_cache), \
         patch("mcp_service.client.chatbot_agent.tool_cache", t_cache), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
         patch("mcp_service.client.chatbot_agent.settings", fake_cfg), \
         patch("mcp_service.client.fast_path.settings", fake_cfg), \
         patch("mcp_service.client.client_app.chatbot_agent.client", fast_mcp), \
         patch("mcp_service.client.chatbot_agent.execute_gemini_agent_stream", side_effect=realistic_gemini_sse):

        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            # 1. Benchmark Cache Hits (N=15)
            cache_latencies = []
            for i in range(15):
                t0 = time.perf_counter()
                r = await client.post(
                    "/api/chat",
                    json={"message": "¿Qué horarios tienen?", "current_cart": []},
                    headers={"Authorization": f"Bearer {tok_cust}", "X-Correlation-Id": f"bench-c-{i}"},
                )
                dt = (time.perf_counter() - t0) * 1000.0
                assert r.status_code == 200
                assert r.json()["cache_status"] in ("HIT_EXACT", "HIT_SEMANTIC")
                cache_latencies.append(dt)

            # 2. Benchmark Fast-Path with MCP Tool (N=10)
            fast_latencies = []
            for i in range(10):
                # Vary grams slightly to bypass DB 2 response cache and measure real Fast-Path + MCP tool
                t0 = time.perf_counter()
                r = await client.post(
                    "/api/chat",
                    json={"message": f"Calcula una receta para preparar {15 + i} gramos de cafe en V60", "current_cart": []},
                    headers={"Authorization": f"Bearer {tok_bar}", "X-Correlation-Id": f"bench-fp-{i}"},
                )
                dt = (time.perf_counter() - t0) * 1000.0
                assert r.status_code == 200
                assert r.json()["cache_status"] == "FAST_PATH"
                fast_latencies.append(dt)

            # 3. Benchmark Streaming Complex Turn TTFT (N=6)
            stream_ttfts = []
            stream_totals = []
            for i in range(6):
                t0 = time.perf_counter()
                ttft = None
                async with client.stream(
                    "POST",
                    "/api/chat/stream",
                    json={"message": f"Que bebida suave me recomiendas para la tarde opcion {i}?", "current_cart": []},
                    headers={"Authorization": f"Bearer {tok_cust}", "X-Correlation-Id": f"bench-s-{i}"},
                ) as resp:
                    assert resp.status_code == 200
                    async for line in resp.aiter_lines():
                        if line.startswith("event: token") and ttft is None:
                            ttft = (time.perf_counter() - t0) * 1000.0
                total = (time.perf_counter() - t0) * 1000.0
                stream_ttfts.append(ttft or total)
                stream_totals.append(total)

    cache_sorted = sorted(cache_latencies)
    fast_sorted = sorted(fast_latencies)
    ttft_sorted = sorted(stream_ttfts)

    print("\n=== BENCHMARK DE LATENCIA SISTEMA CAFÉ IA ===")
    print(f"Cache Hit (DB 2) | p50={_pct(cache_sorted, 50):.2f} ms | p95={_pct(cache_sorted, 95):.2f} ms | SLA < 50 ms")
    print(f"Fast-Path + Tool | p50={_pct(fast_sorted, 50):.2f} ms | p95={_pct(fast_sorted, 95):.2f} ms | SLA < 250 ms")
    print(f"Streaming Gemini | TTFT p50={_pct(ttft_sorted, 50):.2f} ms | TTFT p95={_pct(ttft_sorted, 95):.2f} ms | SLA < 1000 ms")

    assert _pct(cache_sorted, 95) < 50.0
    assert _pct(fast_sorted, 95) < 250.0
    assert _pct(ttft_sorted, 95) < 1000.0
