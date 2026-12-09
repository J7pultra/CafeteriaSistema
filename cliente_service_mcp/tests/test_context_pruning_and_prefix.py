"""
Tests for Dynamic Context Pruning, RBAC Tool Filtering, Prompt Compression,
Sliding Window History, and Byte-for-Byte Prefix Immutability for Gemini Implicit Caching.
"""

import json
from mcp_service.client.context_router import (
    ALL_TOOL_DECLARATIONS,
    build_gemini_prompt_parts,
    format_compact_cart,
    format_compact_catalog,
    route_context,
)
from mcp_service.client.gemini_service import get_system_prompt_for_role


def test_dynamic_tool_pruning_reduces_tools_and_enforces_rbac():
    total_tools = len(ALL_TOOL_DECLARATIONS)
    assert total_tools >= 19

    # 1. Business info query -> minimal bundle (<= 6), no admin tools, no catalog needed
    plan_biz = route_context("¿Cuál es el horario de atención de las sucursales?", "ROLE_CUSTOMER")
    assert 1 <= plan_biz.tools_sent_count <= 6
    assert plan_biz.needs_catalog is False
    tool_names = [t["name"] for t in plan_biz.tools]
    assert "consultar_info_negocio" in tool_names
    assert "create_coffee_product" not in tool_names
    assert "get_sales_metrics" not in tool_names

    # 2. Customer shopping query -> needs catalog, <= 6 tools, no SKU exposed
    plan_shop = route_context("Quiero buscar un cappuccino y agregarlo al carrito", "ROLE_CUSTOMER")
    assert 1 <= plan_shop.tools_sent_count <= 6
    assert plan_shop.needs_catalog is True
    assert plan_shop.include_sku_in_catalog is False
    shop_names = [t["name"] for t in plan_shop.tools]
    assert set(shop_names).issubset({"add_to_cart", "navigate_ui", "search_catalog"})

    # 3. Barista orders & stock -> strictly filtered (no admin CRUD/customers/metrics)
    plan_bar = route_context("Muéstrame los pedidos pendientes", "ROLE_BARISTA")
    assert 1 <= plan_bar.tools_sent_count <= 6
    bar_names = [t["name"] for t in plan_bar.tools]
    assert "list_orders" in bar_names
    for forbidden in ("create_coffee_product", "deactivate_coffee_product", "get_sales_metrics", "list_customers"):
        assert forbidden not in bar_names

    # 4. Admin analytics -> <= 6 tools, no catalog injection needed
    plan_adm = route_context("Dame el resumen de ventas y métricas del dashboard", "ROLE_ADMIN")
    assert 1 <= plan_adm.tools_sent_count <= 6
    assert plan_adm.needs_catalog is False
    assert "get_sales_metrics" in [t["name"] for t in plan_adm.tools]

    # 5. Ambiguous query -> bounded <= 8 tools
    plan_amb = route_context("Hola, ¿en qué me puedes ayudar hoy?", "ROLE_ADMIN")
    assert 1 <= plan_amb.tools_sent_count <= 8


def test_prefix_immutability_for_gemini_implicit_caching():
    """
    Verifies that system_instruction + tools prefix is byte-for-byte identical
    between two distinct turns with different carts, catalogs, and history lengths,
    while all volatile context sits strictly in the trailing contents suffix.
    """
    plan1 = route_context("Busco un cappuccino", "ROLE_CUSTOMER")
    plan2 = route_context("Recomiéndame un latte", "ROLE_CUSTOMER")

    sys1, tools1, contents1 = build_gemini_prompt_parts(
        immutable_system_prompt=get_system_prompt_for_role("ROLE_CUSTOMER"),
        plan=plan1,
        user_prompt="Busco un cappuccino",
        conversation_history=[],
        cart_context=format_compact_cart([]),
        compact_catalog_text=format_compact_catalog(
            [{"id": 1, "name": "Cappuccino", "category": "BEBIDAS_CALIENTES", "price": 3.5, "stockQuantity": 20, "sku": "CAF-1"}],
            include_sku=plan1.include_sku_in_catalog,
        ),
    )
    sys2, tools2, contents2 = build_gemini_prompt_parts(
        immutable_system_prompt=get_system_prompt_for_role("ROLE_CUSTOMER"),
        plan=plan2,
        user_prompt="Recomiéndame un latte",
        conversation_history=[
            {"role": "user", "content": "Busco un cappuccino"},
            {"role": "model", "content": "Tenemos Cappuccino a $3.50."},
        ],
        cart_context=format_compact_cart([{"id": 1, "name": "Cappuccino", "quantity": 2, "price": 3.5}]),
        compact_catalog_text=format_compact_catalog(
            [
                {"id": 1, "name": "Cappuccino", "category": "BEBIDAS_CALIENTES", "price": 3.75, "stockQuantity": 18, "sku": "CAF-1"},
                {"id": 2, "name": "Latte", "category": "BEBIDAS_CALIENTES", "price": 3.25, "stockQuantity": 15, "sku": "CAF-2"},
            ],
            include_sku=plan2.include_sku_in_catalog,
        ),
    )

    # Static prefix MUST be 100% byte-for-byte identical!
    prefix_bytes_1 = json.dumps({"system_instruction": sys1, "tools": tools1}, sort_keys=True).encode("utf-8")
    prefix_bytes_2 = json.dumps({"system_instruction": sys2, "tools": tools2}, sort_keys=True).encode("utf-8")
    assert prefix_bytes_1 == prefix_bytes_2

    # Volatile data MUST NOT leak into system_instruction
    assert "Vacío" not in sys1
    assert "Cappuccino a $3.50" not in sys2
    assert "Total carrito" not in sys2
    assert "3.75" not in sys2
    assert "CAF-1" not in contents1[-1]["parts"][0]["text"]  # SKU hidden from customer

    # Volatile data MUST reside strictly at the trailing user turn of contents
    trailing_text = contents2[-1]["parts"][0]["text"]
    assert "2x Cappuccino" in trailing_text
    assert "2|Latte|BEBIDAS_CALIENTES|3.25|15" in trailing_text
    assert "Consulta del usuario: Recomiéndame un latte" in trailing_text


def test_sliding_window_history_truncation():
    long_history = [
        {"role": "user" if i % 2 == 0 else "model", "content": f"Turn {i}: " + ("x" * 600)}
        for i in range(20)
    ]
    plan = route_context("¿Cuál es el horario?", "ROLE_CUSTOMER")
    _, _, contents = build_gemini_prompt_parts(
        immutable_system_prompt=get_system_prompt_for_role("ROLE_CUSTOMER"),
        plan=plan,
        user_prompt="¿Cuál es el horario?",
        conversation_history=long_history,
        cart_context="Vacío",
        compact_catalog_text=None,
        max_turns=6,
    )
    # 12 history messages + 1 current turn = 13 max
    assert len(contents) == 13
    # Older verbose messages are truncated cleanly
    assert len(contents[0]["parts"][0]["text"]) <= 425
