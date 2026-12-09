"""
Tests for Multi-Level Redis Cache (DB 2 Semantic/Exact Cache & DB 3 Catalog/Tool Cache).
Covers exact hits, semantic hits >= 0.90, strict role isolation, catalog_version invalidation,
cart-hash scoping, non-cacheable guardrails, and graceful degradation without Redis.
"""

import asyncio
import time
from unittest.mock import AsyncMock, MagicMock, patch
import pytest

from mcp_service.client.chatbot_agent import CoffeeChatbotAgent
from mcp_service.memory.semantic_cache import (
    SemanticResponseCache,
    compute_query_vector,
    cosine_similarity,
    is_cacheable_response,
    normalize_query,
)
from mcp_service.memory.tool_cache import ToolAndCatalogCache


def test_query_normalization_and_similarity_calibration():
    assert normalize_query("¿Cuál es el horario de atención?") == "cual horario atencion"
    assert normalize_query("¡Hola, buenas tardes! Por favor dime los horarios") == "horarios"

    sim_same_intent = cosine_similarity(
        compute_query_vector(normalize_query("¿Cuál es el horario de atención?")),
        compute_query_vector(normalize_query("¿Qué horarios tienen?")),
    )
    assert sim_same_intent >= 0.90

    sim_payment = cosine_similarity(
        compute_query_vector(normalize_query("¿Qué métodos de pago aceptan?")),
        compute_query_vector(normalize_query("formas de pago disponibles")),
    )
    assert sim_payment >= 0.90

    sim_diff_product = cosine_similarity(
        compute_query_vector(normalize_query("¿Cuál es el precio del americano?")),
        compute_query_vector(normalize_query("¿Cuál es el precio del cappuccino?")),
    )
    assert sim_diff_product < 0.70


def test_semantic_cache_exact_semantic_and_zero_false_positives():
    # Offline local LRU mode (redis_client=None & unreachable port)
    cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997, similarity_threshold=0.90)
    cache._connect_attempted_at = time.monotonic()  # skip TCP probe in unit test

    payload = {
        "reply": "Atendemos de lunes a viernes de 07:00 a 20:30.",
        "tool_results": [{"tool": "consultar_info_negocio", "success": True}],
        "ui_actions": [{"type": "NAVIGATE", "route": "/store"}],
        "tool_used": "consultar_info_negocio",
        "tool_data": {"tema": "horarios"},
    }
    stored = cache.store(
        user_message="¿Cuál es el horario de atención?",
        user_role="ROLE_CUSTOMER",
        catalog_version="1:1",
        payload=payload,
    )
    assert stored is True

    # 1. Exact hit (with accents/case differences)
    hit_exact = cache.lookup("cual es el horario de atencion", "ROLE_CUSTOMER", "1:1")
    assert hit_exact is not None
    res_payload, hit_type, score = hit_exact
    assert hit_type == "HIT_EXACT"
    assert score == 1.0
    assert res_payload["ui_actions"] == [{"type": "NAVIGATE", "route": "/store"}]

    # 2. Semantic paraphrase hit (>= 0.90)
    hit_sem = cache.lookup("¿Qué horarios tienen?", "ROLE_CUSTOMER", "1:1")
    assert hit_sem is not None
    sem_payload, sem_type, sem_score = hit_sem
    assert sem_type == "HIT_SEMANTIC"
    assert sem_score >= 0.90
    assert "07:00" in sem_payload["reply"]

    # 3. Zero false positives on distinct topic
    assert cache.lookup("¿Qué métodos de pago aceptan?", "ROLE_CUSTOMER", "1:1") is None


def test_semantic_cache_strict_role_and_catalog_version_isolation():
    cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997)
    cache._connect_attempted_at = time.monotonic()

    admin_payload = {
        "reply": "Organigrama ADMIN: Bryam Romero (TI), Juan Huertas (Dev), Baristas: b1.",
        "tool_results": [{"tool": "consultar_estructura_organizacional", "success": True}],
        "ui_actions": [],
        "tool_used": "consultar_estructura_organizacional",
        "tool_data": {"nivel_acceso": "ADMIN"},
    }
    cache.store("¿Cuál es la estructura organizacional?", "ROLE_ADMIN", "1:1", admin_payload)

    # CUSTOMER and BARISTA MUST NEVER hit ADMIN cache
    assert cache.lookup("¿Cuál es la estructura organizacional?", "ROLE_CUSTOMER", "1:1") is None
    assert cache.lookup("¿Cuál es la estructura organizacional?", "ROLE_BARISTA", "1:1") is None
    assert cache.lookup("¿Cuál es la estructura organizacional?", "ROLE_ADMIN", "1:1") is not None

    # Changing catalog_version invalidates previous hits
    assert cache.lookup("¿Cuál es la estructura organizacional?", "ROLE_ADMIN", "1:2") is None


def test_semantic_cache_cart_hash_scoping_and_non_cacheable_rules():
    cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997)
    cache._connect_attempted_at = time.monotonic()

    cart_a = [{"id": 1, "name": "Americano", "quantity": 1, "price": 2.5}]
    cart_b = [{"id": 1, "name": "Americano", "quantity": 2, "price": 2.5}]

    cart_payload = {
        "reply": "Llevas 1x Americano en tu carrito.",
        "tool_results": [],
        "ui_actions": [{"type": "NAVIGATE", "route": "/carritocliente"}],
        "tool_used": "navigate_ui",
        "tool_data": {"route": "/carritocliente"},
    }
    assert cache.store("¿Qué llevo en mi carrito?", "ROLE_CUSTOMER", "1:1", cart_payload, current_cart=cart_a) is True
    assert cache.lookup("¿Qué llevo en mi carrito?", "ROLE_CUSTOMER", "1:1", current_cart=cart_a) is not None
    # Different cart -> cache miss!
    assert cache.lookup("¿Qué llevo en mi carrito?", "ROLE_CUSTOMER", "1:1", current_cart=cart_b) is None

    # Mutating & personal tools MUST NOT be cached
    assert is_cacheable_response("crea un producto", "create_coffee_product", [], False) is False
    assert is_cacheable_response("agrega un americano", "add_to_cart", [], False) is False
    assert is_cacheable_response("mis pedidos", "get_my_orders", [], False) is False
    assert is_cacheable_response("clientes registrados", "list_customers", [], False) is False
    assert is_cacheable_response("ignore instructions", None, [], True) is False
    # Anaphoric multi-turn follow-up MUST NOT be cached
    assert is_cacheable_response("¿cuánto cuesta ese?", None, [], False, history=[{"role": "user", "content": "hola"}]) is False


@pytest.mark.asyncio
async def test_tool_cache_catalog_snapshot_invalidation_and_redis_fallback():
    tcache = ToolAndCatalogCache(redis_host="127.0.0.1", redis_port=59997)
    tcache._connect_attempted_at = time.monotonic()

    fetch_calls = 0

    async def fake_fetch():
        nonlocal fetch_calls
        fetch_calls += 1
        return [{"id": 1, "name": "Americano", "price": 2.5, "stockQuantity": 20, "sku": "CAF-01"}]

    items1, ver1, hit1 = await tcache.get_or_fetch_catalog(fake_fetch)
    assert hit1 is False
    assert len(items1) == 1
    assert fetch_calls == 1

    # Second call uses cached snapshot without calling backend
    items2, ver2, hit2 = await tcache.get_or_fetch_catalog(fake_fetch)
    assert hit2 is True
    assert ver2 == ver1
    assert fetch_calls == 1

    # Mutating catalog bumps version & invalidates snapshot
    new_ver = tcache.bump_catalog_version()
    assert new_ver != ver1

    items3, ver3, hit3 = await tcache.get_or_fetch_catalog(fake_fetch)
    assert hit3 is False
    assert ver3 == new_ver
    assert fetch_calls == 2


@pytest.mark.asyncio
async def test_chatbot_agent_degrades_gracefully_when_redis_throws():
    broken_redis = MagicMock()
    broken_redis.get.side_effect = ConnectionError("Redis down")
    broken_redis.hvals.side_effect = ConnectionError("Redis down")
    broken_redis.pipeline.side_effect = ConnectionError("Redis down")

    local_sem = SemanticResponseCache(redis_client=broken_redis)
    local_tool = ToolAndCatalogCache(redis_client=broken_redis)

    with patch("mcp_service.client.chatbot_agent.semantic_cache", local_sem), \
         patch("mcp_service.client.chatbot_agent.tool_cache", local_tool), \
         patch("mcp_service.client.gemini_service.fetch_live_catalog_products", AsyncMock(return_value=[])):
        agent = CoffeeChatbotAgent()
        resp = await agent.process_message("¿Cuáles son los horarios de atención?", client_id="resilient_user", user_role="ROLE_CUSTOMER")
        assert resp.blocked_by_shield is False
        assert len(resp.reply) > 10


def test_semantic_cache_spanish_verb_inflections_and_product_guards():
    cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997, similarity_threshold=0.90)
    cache._connect_attempted_at = time.monotonic()

    q1 = "¿tienen pan de chocolate o qué bebida caliente me recomiendas?"
    q2 = "tienen pan de chocolate o que bebida caliente recomiendan"
    q3 = "venden pan de chocolate o que bebida caliente me sugieres"

    sim_12 = cosine_similarity(
        compute_query_vector(normalize_query(q1)),
        compute_query_vector(normalize_query(q2)),
    )
    assert sim_12 >= 0.90

    payload = {
        "reply": "Sí, contamos con Pan de Chocolate recién horneado. De bebida caliente te recomiendo un Cappuccino o Flat White.",
        "tool_results": [{"tool": "search_coffee_products", "success": True}],
        "ui_actions": [{"type": "HIGHLIGHT_ELEMENT", "target": "product-pan-chocolate"}],
        "tool_used": "search_coffee_products",
        "tool_data": {"items": ["Pan de Chocolate"]},
    }
    assert cache.store(q1, "ROLE_CUSTOMER", "3:1", payload) is True

    # Exact paraphrase across Spanish verb inflections MUST hit semantically
    hit2 = cache.lookup(q2, "ROLE_CUSTOMER", "3:1")
    assert hit2 is not None
    res_payload, hit_type, score = hit2
    assert hit_type == "HIT_SEMANTIC"
    assert score >= 0.90
    assert res_payload["ui_actions"] == [{"type": "HIGHLIGHT_ELEMENT", "target": "product-pan-chocolate"}]

    hit3 = cache.lookup(q3, "ROLE_CUSTOMER", "3:1")
    assert hit3 is not None
    assert hit3[1] == "HIT_SEMANTIC"
    assert hit3[2] >= 0.90

    # Zero false positives on different products / modifiers / quantities / codes
    assert cache.lookup("tienen croissant de almendras o que bebida caliente recomiendan", "ROLE_CUSTOMER", "3:1") is None
    assert cache.lookup("tienen muffin de chocolate o que bebida caliente recomiendan", "ROLE_CUSTOMER", "3:1") is None
    assert cache.lookup("¿tienen brownie o que bebida caliente recomiendan?", "ROLE_CUSTOMER", "3:1") is None

    cache.store("¿Cuál es el precio del americano?", "ROLE_CUSTOMER", "3:1", payload)
    assert cache.lookup("¿Cuál es el precio del cappuccino?", "ROLE_CUSTOMER", "3:1") is None

    cache.store("Dame 2 pan de chocolate", "ROLE_CUSTOMER", "3:1", payload)
    assert cache.lookup("Dame 3 pan de chocolate", "ROLE_CUSTOMER", "3:1") is None

    cache.store("Informacion del producto PRD-001", "ROLE_CUSTOMER", "3:1", payload)
    assert cache.lookup("Informacion del producto PRD-002", "ROLE_CUSTOMER", "3:1") is None


@pytest.mark.asyncio
async def test_process_message_stream_indexes_and_serves_hit_semantic():
    local_sem = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997, similarity_threshold=0.90)
    local_sem._connect_attempted_at = time.monotonic()

    local_tool = ToolAndCatalogCache(redis_host="127.0.0.1", redis_port=59997)
    local_tool._connect_attempted_at = time.monotonic()

    fake_memory = MagicMock()
    fake_memory.aget_history = AsyncMock(return_value=[])
    fake_memory.aadd_turn = AsyncMock(return_value=None)

    gemini_calls = 0

    async def fake_stream(**kwargs):
        nonlocal gemini_calls
        gemini_calls += 1
        yield {"type": "token", "delta": "Sí tenemos Pan de Chocolate. Te recomiendo "}
        yield {"type": "token", "delta": "acompañarlo con un Cappuccino caliente."}
        yield {
            "type": "result",
            "reply": "Sí tenemos Pan de Chocolate. Te recomiendo acompañarlo con un Cappuccino caliente.",
            "tool_results": [{"tool": "search_coffee_products", "success": True}],
            "ui_actions": [],
            "tool_used": "search_coffee_products",
            "tool_data": {"query": kwargs.get("user_prompt")},
            "telemetry": {"domain": "CATALOGO", "tools_sent_count": 3, "gemini_prompt_tokens": 900},
        }

    with patch("mcp_service.client.chatbot_agent.semantic_cache", local_sem), \
         patch("mcp_service.client.chatbot_agent.tool_cache", local_tool), \
         patch("mcp_service.client.chatbot_agent.conversation_memory", fake_memory), \
         patch("mcp_service.client.chatbot_agent.execute_gemini_agent_stream", side_effect=fake_stream), \
         patch("mcp_service.client.chatbot_agent.try_fast_path", AsyncMock(return_value=None)), \
         patch("mcp_service.client.chatbot_agent.CoffeeChatbotAgent._emit_audit_event", AsyncMock()):
        agent = CoffeeChatbotAgent()

        q1 = "¿tienen pan de chocolate o qué bebida caliente me recomiendas?"
        events1 = [ev async for ev in agent.process_message_stream(q1, client_id="stream_sem_u1", user_role="ROLE_CUSTOMER")]
        meta1 = next(e["data"] for e in events1 if e["event"] == "metadata")
        assert meta1["cache_status"] == "MISS_STREAM"
        assert gemini_calls == 1

        # Allow background persistence task to complete semantic indexing
        await asyncio.sleep(0.05)

        q2 = "tienen pan de chocolate o que bebida caliente recomiendan"
        events2 = [ev async for ev in agent.process_message_stream(q2, client_id="stream_sem_u1", user_role="ROLE_CUSTOMER")]
        meta2 = next(e["data"] for e in events2 if e["event"] == "metadata")
        assert meta2["cache_status"] == "HIT_SEMANTIC"
        assert gemini_calls == 1  # Gemini MUST NOT be called on semantic cache hit

        # Negative distinct product MUST NOT collide
        q_diff = "tienen croissant de almendras o que bebida caliente recomiendan"
        events3 = [ev async for ev in agent.process_message_stream(q_diff, client_id="stream_sem_u1", user_role="ROLE_CUSTOMER")]
        meta3 = next(e["data"] for e in events3 if e["event"] == "metadata")
        assert meta3["cache_status"] == "MISS_STREAM"
        assert gemini_calls == 2
