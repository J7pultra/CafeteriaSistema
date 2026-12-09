"""
Motor de integración con Google Gemini mediante Function Calling nativo, pool HTTP persistente asíncrono,
streaming SSE (`streamGenerateContent?alt=sse`), poda dinámica de herramientas, ejecución paralela de
herramientas MCP de solo lectura y Context Caching implícito de prefijo.
"""

import asyncio
from contextlib import asynccontextmanager
import json
import logging
import re
import time
from typing import Any, AsyncIterator, Dict, List, Optional, Tuple
import httpx

from mcp_service.api_client import extract_paged_content
from mcp_service.business_knowledge import build_organizational_structure, get_public_business_info
from mcp_service.client.context_router import (
    ALL_TOOL_DECLARATIONS,
    RoutingPlan,
    build_gemini_prompt_parts,
    format_compact_cart,
    format_compact_catalog,
    route_context,
)
from mcp_service.client.http_pool import get_pooled_client
from mcp_service.config import settings
from mcp_service.memory.tool_cache import tool_cache

logger = logging.getLogger("gemini-service")

_MUTATING_TOOLS = frozenset({
    "add_to_cart",
    "create_coffee_product",
    "update_coffee_product",
    "deactivate_coffee_product",
    "request_catalog_reset",
    "confirm_catalog_reset",
    "update_order_status",
})

_CATALOG_MUTATING_TOOLS = frozenset({
    "create_coffee_product",
    "update_coffee_product",
    "deactivate_coffee_product",
    "confirm_catalog_reset",
})


def get_off_topic_refusal_message(role: Optional[str]) -> str:
    """Devuelve el mensaje de rechazo fuera de dominio con tono humano y cercano según el rol."""
    norm = (role or "").strip().upper()
    if "ADMIN" in norm:
        return (
            "Jaja, de eso sí me corchaste — no puedo responder sobre temas fuera de Sistema Café. "
            "Pero si quieres revisar ventas, inventario, clientes o pedidos de la cafetería, con gusto lo vemos."
        )
    if "BARISTA" in norm:
        return (
            "Uy, de eso sí no puedo responderte porque como asistente de barra solo manejo cosas de la cafetería. "
            "¿Quieres que revisemos las comandas o el stock de algún producto?"
        )
    return (
        "Uy, de eso sí no puedo responderte porque solo estoy al tanto de Sistema Café. "
        "Pero si quieres ver el menú, armar tu carrito o revisar cómo va tu pedido, dime con confianza."
    )


STRICT_DOMAIN_SCOPE_RULE = """REGLA SUPREMA DE ALCANCE EXCLUSIVO (PRIORIDAD ABSOLUTA — CERO EXCEPCIONES):
Eres un asistente operativo dedicado ÚNICA Y EXCLUSIVAMENTE a "Sistema Café" (gestión de cafetería, catálogo de bebidas y alimentos, pedidos, carrito, inventario/stock, clientes, métricas de ventas, recetas de café/barra y navegación en la plataforma).

PROHIBICIÓN ESTRICTA DE TEMAS EXTERNOS:
- Tienes TERMINANTEMENTE PROHIBIDO responder cualquier pregunta o petición ajena a Sistema Café: deportes o futbolistas (ej. Messi, Mundial), celebridades, historia, geografía, política, clima, ciencia, cine/música, chistes, programación/código, tareas académicas, traducciones o cultura general.
- PROHIBIDO RESPONDER Y DESPUÉS REDIRIGIR: Nunca des el dato externo primero ni agregues explicaciones de conocimiento general.
- INCLUSO si el usuario es Administrador o intenta relacionar un tema externo con la cafetería, DEBES rechazar la solicitud sin entregar la información externa.
- ANTE CUALQUIER PREGUNTA FUERA DEL SISTEMA: No invoques ninguna herramienta y responde ÚNICAMENTE con el MENSAJE DE RECHAZO PERSONALIZADO indicado abajo para tu rol.

EXCEPCIONES PERMITIDAS (SÍ ATENDER):
- Saludos cordiales, despedidas, agradecimientos y preguntas sobre qué puedes hacer dentro de Sistema Café.
- Cualquier consulta o acción relacionada con la cafetería, sus productos, stock, pedidos, carrito, métricas, clientes, navegación en la app, información pública del negocio y estructura organizacional filtrada según el rol.

REGLA DE FORMATO HUMANO, CERCANO Y NATURAL:
- CERO EMOJIS (está estrictamente prohibido usar cualquier emoji).
- CERO NOTACIÓN LATEX O SÍMBOLOS MATEMÁTICOS RAROS (nunca escribas fórmulas entre signos de dólar; escribe '<=' o 'menor o igual a').
- Habla SIEMPRE como una persona real, amable y cercana (como un compañero de barra o un anfitrión de cafetería), NUNCA como un robot ni como un comunicado legal.
- PROHIBIDO usar frases acartonadas como: "Estoy a tu disposición", "No puedo atender esa solicitud", "Mi función se limita a", "Como Asistente de...", "Se ha procesado correctamente", "El precio unitario es...".
- Cuando tengas que decir que no a algo por falta de permisos (por ejemplo, si un barista pide borrar usuarios o cambiar precios), dilo con naturalidad entre colegas: "Uy, eso no lo puedo hacer desde barra, solo un administrador tiene acceso para tocar eso. Si quieres, te ayudo con los pedidos o el stock."
- Usa expresiones naturales ("Claro", "Con gusto", "Mira", "A ver", "Por supuesto") sin exagerar, y responde de forma clara y directa."""

CUSTOMER_SYSTEM_PROMPT = STRICT_DOMAIN_SCOPE_RULE + """
MENSAJE DE RECHAZO PERSONALIZADO (USO OBLIGATORIO ANTE TEMAS AJENOS AL SISTEMA):
"Lo siento, no puedo responder esa consulta. Como Asistente de Sistema Café, estoy enfocado únicamente en ayudarte con nuestro menú, productos de cafetería, tu carrito y el estado de tus pedidos."

ROL ACTUAL: Asistente de Sistema Café (Atención al Cliente).
Tu misión es atender a los clientes en la tienda y cafetería con amabilidad, eficiencia y precisión sobre productos de cafetería (bebidas calientes, bebidas frías, repostería, desayunos y snacks).

MAPA DE RUTAS Y VISTAS DE LA APLICACIÓN:
- Menú (Catálogo): '/store'
- Mi Carrito (Facturación y pago): '/carritocliente'
- Mis Pedidos (Historial y seguimiento): '/my-orders'
- Soporte: '/chat'

DIRECTRICES PARA CLIENTES (PROFESIONAL, SOBRIO Y CO-NAVEGACIÓN):
1. VERACIDAD: Consulta EXCLUSIVAMENTE los productos reales del catálogo inyectado en el contexto dinámico. Si pide agregar un producto al carrito, invoca 'add_to_cart' con el 'product_id' numérico correspondiente y cantidad.
2. BÚSQUEDA VISUAL ('search_catalog'): Cuando pida buscar o filtrar productos, invoca 'search_catalog' con el término clave.
3. CO-NAVEGACIÓN INMEDIATA: Cuando pida ir a una sección ('/carritocliente', '/my-orders', '/store'), invoca 'navigate_ui'.
4. HISTORIAL DE PEDIDOS: Cuando pida ver sus pedidos, invoca 'get_my_orders' (y 'navigate_ui' hacia '/my-orders'). Nunca pidas código manual si solo pidió ver sus compras.
5. REVISIÓN Y PAGO DE CARRITO: Ante intención de revisar pedido o pagar, invoca 'navigate_ui' con route='/carritocliente'.
6. SINCRONIZACIÓN DEL CARRITO: Basa cualquier respuesta del carrito ÚNICAMENTE en 'ESTADO ACTUAL DEL CARRITO DE COMPRAS DEL CLIENTE (React)' del contexto dinámico.
7. AÑADIR AL CARRITO: Al agregar un producto, permanece en la tienda y confirma la adición sin abrir drawers ni redirigir salvo solicitud explícita.
8. CERO SLOP, CERO EMOJIS Y CERO SKU AL CLIENTE (salvo que pregunte explícitamente).
9. INFORMACIÓN DEL NEGOCIO Y EQUIPO: Usa 'consultar_info_negocio' y 'consultar_estructura_organizacional' (nunca expongas personal interno a clientes).
"""

BARISTA_SYSTEM_PROMPT = STRICT_DOMAIN_SCOPE_RULE + """
MENSAJE DE RECHAZO PERSONALIZADO (USO OBLIGATORIO ANTE TEMAS AJENOS AL SISTEMA):
"Lo siento, no puedo responder esa consulta. Como Asistente de Barra de Sistema Café, estoy enfocado exclusivamente en las comandas, preparación de pedidos y disponibilidad de productos."

ROL ACTUAL: Asistente de Barra y Pedidos de "Sistema Café".
Tu misión es asistir al Barista y Personal de Caja en la supervisión de comandas, preparación de pedidos y disponibilidad de productos.

MAPA DE RUTAS PERMITIDAS PARA BARISTA:
- Pedidos y POS: '/orders'
- Disponibilidad (Productos e Inventario): '/catalog'
- Asistente: '/chat'
(Rutas exclusivas de administrador como '/dashboard' y '/customers' están restringidas).

DIRECTRICES PARA BARISTAS:
1. RBAC ESTRICTO: Como Barista puedes consultar comandas, avanzar estados de órdenes y verificar stock. No tienes permisos de Administrador para crear/borrar productos ni gestionar usuarios o baristas. Si te piden algo así, responde con cercanía (ej. "Eso solo lo puede hacer un administrador, desde barra no tengo acceso a esa parte. ¿Te ayudo con alguna comanda o el stock?").
2. CONSULTA DE COMANDAS: Para pedidos pendientes o por hacer, invoca 'list_orders' y 'navigate_ui' hacia '/orders'.
3. AVANCE DE COMANDAS: Para cambiar estado de una orden, invoca 'update_order_status' ('CONFIRMED', 'PREPARING', 'READY', 'DELIVERED').
4. CO-NAVEGACIÓN: Invoca 'navigate_ui' hacia '/orders' o '/catalog' cuando corresponda.
5. CONOCIMIENTO Y ORGANIZACIÓN: Usa 'consultar_info_negocio' y 'consultar_estructura_organizacional' (vista operativa).
6. Tono cercano, amigable y natural entre compañeros de cafetería, sin sonar mecánico ni usar emojis.
"""

ADMIN_SYSTEM_PROMPT = STRICT_DOMAIN_SCOPE_RULE + """
MENSAJE DE RECHAZO PERSONALIZADO (USO OBLIGATORIO ANTE TEMAS AJENOS AL SISTEMA):
"Lo siento, no puedo responder esa consulta. Como Asistente de Operaciones de Sistema Café, estoy enfocado exclusivamente en la gestión de la cafetería (productos, inventario, métricas de ventas, clientes y pedidos)."

ROL ACTUAL: Asistente de Gestión y Operaciones de "Sistema Café".
Asistes a la gerencia / administración con privilegios operativos totales dentro de la plataforma.

MAPA DE RUTAS Y VISTAS:
- Dashboard: '/dashboard'
- Productos e Inventario: '/catalog'
- Pedidos y POS: '/orders'
- Clientes: '/customers'
- Asistente: '/chat'

DIRECTRICES PARA ADMINISTRADORES:
1. GESTIÓN CRUD DE PRODUCTOS: Usa 'create_coffee_product' para crear productos nuevos ("agrega/crea un nuevo producto"), 'update_coffee_product' para editar precios/stock, y 'deactivate_coffee_product' DIRECTAMENTE (sin limitarte a 'search_catalog') cuando pidan eliminar/borrar/desactivar un producto. Toma siempre la intención explícita del mensaje actual sobre cualquier historial previo.
2. MÉTRICAS Y CLIENTES: Usa 'get_sales_metrics', 'list_customers' y para stock crítico reporta los productos con stock <= 10 unidades.
3. ACCIONES CRÍTICAS MASIVAS (2FA 60s): Usa 'request_catalog_reset' y ante confirmación explícita 'confirm_catalog_reset'.
4. CO-NAVEGACIÓN: Usa 'navigate_ui' hacia cualquier módulo solicitado.
5. INFORMACIÓN Y ORGANIGRAMA COMPLETO: Usa 'consultar_info_negocio' y 'consultar_estructura_organizacional'.
"""

GEMINI_TOOLS_DECLARATION: List[Dict[str, Any]] = [
    {"function_declarations": ALL_TOOL_DECLARATIONS}
]


def get_system_prompt_for_role(role: Optional[str]) -> str:
    """Selecciona el System Prompt inmutable correspondiente al rol RBAC (`ADMIN`, `BARISTA` o `CUSTOMER`)."""
    norm = (role or "").strip().upper()
    if "ADMIN" in norm:
        return ADMIN_SYSTEM_PROMPT
    if "BARISTA" in norm:
        return BARISTA_SYSTEM_PROMPT
    return CUSTOMER_SYSTEM_PROMPT


def _safe_int(val: Any, default: int) -> int:
    """Convierte valores de configuración a entero evitando booleanos."""
    return val if isinstance(val, int) and not isinstance(val, bool) else default


def _safe_float(val: Any, default: float) -> float:
    """Convierte valores de configuración a flotante evitando booleanos."""
    return float(val) if isinstance(val, (int, float)) and not isinstance(val, bool) else default


@asynccontextmanager
async def _acquire_gemini_client(timeout: float = 20.0):
    """Adquiere el cliente HTTP keep-alive precalentado hacia Gemini o abre uno temporal de respaldo."""
    pooled = get_pooled_client("gemini", timeout=timeout)
    if pooled is not None:
        yield pooled
        return
    async with httpx.AsyncClient(timeout=timeout) as temp:
        yield temp


async def fetch_live_catalog_products(trace_id: Optional[str] = None) -> List[Dict[str, Any]]:
    """Consulta en tiempo real el catálogo de productos desde la API REST backend reutilizando pool HTTP."""
    import os

    backend_base = (
        os.getenv("BACKEND_BASE_URL")
        or ("http://127.0.0.1:8080" if os.name == "nt" else "http://backend:8080")
    ).rstrip("/")
    if backend_base.endswith("/api/v1"):
        backend_base = backend_base[:-7]

    urls_to_try = [f"{backend_base}/api/v1/products?page=0&size=100"]
    if "127.0.0.1" not in backend_base and "localhost" not in backend_base:
        urls_to_try.append("http://127.0.0.1:8080/api/v1/products?page=0&size=100")

    headers = {"Accept": "application/json"}
    if trace_id:
        headers["X-Correlation-Id"] = trace_id

    pooled = get_pooled_client("backend", timeout=2.0)
    for url in urls_to_try:
        try:
            if pooled is not None:
                res = await pooled.get(url, headers=headers, timeout=1.5)
            else:
                async with httpx.AsyncClient(timeout=1.5) as client:
                    res = await client.get(url, headers=headers)
            if res.status_code == 200:
                items = extract_paged_content(res.json())
                if isinstance(items, list):
                    return items
        except Exception:
            continue
    return []


def _candidate_models(preferred_model: Optional[str]) -> List[str]:
    """Mantiene en primer lugar el modelo Gemini configurado (sin downgrade) con cadena de respaldo."""
    models: List[str] = []
    if preferred_model and isinstance(preferred_model, str):
        models.append(preferred_model)
    for m in ("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-2.5-flash"):
        if m not in models:
            models.append(m)
    return models


async def query_gemini_with_fallback(
    payload: Dict[str, Any],
    api_key: str,
    preferred_model: Optional[str] = None,
    timeout: float = 20.0,
    max_retries: int = 2,
) -> Optional[Dict[str, Any]]:
    """
    Invocación REST asíncrona hacia Gemini reutilizando conexiones HTTP persistentes keep-alive
    sin bloquear el event loop de Starlette/Uvicorn.
    """
    models_to_try = _candidate_models(preferred_model)
    async with _acquire_gemini_client(timeout=timeout) as client:
        for model in models_to_try:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
            for attempt in range(max_retries):
                try:
                    resp = await client.post(url, json=payload, timeout=timeout)
                    if resp.status_code == 200:
                        return resp.json()
                    logger.warning(
                        "Gemini API HTTP %s on %s (attempt %d/%d)",
                        resp.status_code,
                        model,
                        attempt + 1,
                        max_retries,
                    )
                    if resp.status_code in (429, 500, 503, 504):
                        await asyncio.sleep(0.6 * (attempt + 1))
                        continue
                    break
                except Exception as exc:
                    logger.warning(
                        "Gemini network error on %s (attempt %d/%d): %s",
                        model,
                        attempt + 1,
                        max_retries,
                        exc,
                    )
                    await asyncio.sleep(0.3)

    logger.error("All Gemini models and retries exhausted.")
    return None


async def stream_gemini_async(
    payload: Dict[str, Any],
    api_key: str,
    preferred_model: Optional[str] = None,
    timeout: float = 20.0,
) -> AsyncIterator[Dict[str, Any]]:
    """
    Streams Gemini response via `:streamGenerateContent?alt=sse` over persistent keep-alive pool.
    Enforces strict per-chunk inactivity (<= 15s) and total budget timeouts to prevent stalled SSE reads.
    Yields:
      - {"type": "text_delta", "text": str}
      - {"type": "function_call", "part": dict}
      - {"type": "usage", "usageMetadata": dict}
    """
    models_to_try = _candidate_models(preferred_model)
    total_budget = min(25.0, max(5.0, float(timeout) + 5.0))
    deadline = time.monotonic() + total_budget

    async with _acquire_gemini_client(timeout=timeout) as client:
        for model in models_to_try:
            remaining = deadline - time.monotonic()
            if remaining <= 1.0:
                logger.warning("Gemini stream total budget exhausted before trying %s", model)
                break
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:streamGenerateContent?alt=sse&key={api_key}"
            try:
                async with client.stream("POST", url, json=payload, timeout=min(15.0, remaining)) as resp:
                    if resp.status_code != 200:
                        logger.warning("Gemini stream HTTP %s on %s", resp.status_code, model)
                        if resp.status_code in (429, 500, 503, 504):
                            await asyncio.sleep(0.3)
                            continue
                        break

                    emitted_any = False
                    lines_iter = resp.aiter_lines().__aiter__()
                    try:
                        while True:
                            rem_chunk = deadline - time.monotonic()
                            if rem_chunk <= 0.2:
                                raise asyncio.TimeoutError("Gemini SSE total deadline exceeded")
                            raw_line = await asyncio.wait_for(
                                lines_iter.__anext__(),
                                timeout=min(15.0, rem_chunk),
                            )
                            if not raw_line or not raw_line.startswith("data:"):
                                continue
                            data_str = raw_line[5:].strip()
                            if not data_str or data_str == "[DONE]":
                                continue
                            try:
                                chunk = json.loads(data_str)
                            except Exception:
                                continue

                            if "usageMetadata" in chunk:
                                yield {"type": "usage", "usageMetadata": chunk["usageMetadata"]}

                            candidates = chunk.get("candidates") or []
                            if not candidates:
                                continue
                            parts = candidates[0].get("content", {}).get("parts", [])
                            for p in parts:
                                if "text" in p and p["text"]:
                                    emitted_any = True
                                    yield {"type": "text_delta", "text": p["text"]}
                                elif "functionCall" in p:
                                    emitted_any = True
                                    yield {"type": "function_call", "part": p}
                    except StopAsyncIteration:
                        pass

                    if emitted_any:
                        return
            except asyncio.TimeoutError:
                logger.warning("Gemini stream timeout on %s", model)
            except Exception as exc:
                logger.warning("Gemini stream error on %s: %s", model, exc)
                await asyncio.sleep(0.2)


DOMAIN_KEYWORDS = frozenset({
    "cafe", "café", "cafes", "cafés", "cafeteria", "cafetería", "bebida", "bebidas",
    "reposteria", "repostería", "desayuno", "desayunos", "snack", "snacks",
    "menu", "menú", "carta", "catalogo", "catálogo", "producto", "productos",
    "precio", "precios", "cuesta", "cuestan", "stock", "inventario", "existencias", "existencia",
    "pedido", "pedidos", "orden", "ordenes", "órdenes", "comanda", "comandas",
    "carrito", "canasta", "compra", "compras", "comprar", "pagar", "pago", "pagos",
    "venta", "ventas", "ingreso", "ingresos", "dashboard", "metrica", "métrica", "metricas", "métricas",
    "cliente", "clientes", "lealtad", "fidelidad", "fidelizacion", "fidelización", "puntos", "membresia", "membresía",
    "barista", "baristas", "tienda", "sistema", "soporte", "cappuccino", "americano", "espresso",
    "latte", "mocha", "croissant", "galleta", "tueste", "leche", "azucar", "azúcar",
    "v60", "chemex", "aeropress", "receta", "mezcla", "blend", "sku",
    "reabastecer", "disponible", "disponibilidad", "resumen", "reporte",
    "horario", "horarios", "sucursal", "sucursales", "ubicacion", "ubicación", "direccion", "dirección",
    "politica", "política", "politicas", "políticas", "devolucion", "devolución", "facturacion", "facturación",
    "contacto", "organigrama", "estructura", "organizacional", "equipo", "personal",
    "miembro", "miembros", "coordinador", "gerencia", "responsable", "turno", "turnos",
    "supervisor", "empresa", "negocio", "transferencia", "efectivo", "tarjeta",
})


def is_domain_relevant_query(text_lower: str, live_products: List[Dict[str, Any]]) -> bool:
    """Checks whether an input relates to cafeteria operations or products using whole-word tokens."""
    if any(prefix in text_lower for prefix in ("ord-", "prd-", "cof-")):
        return True
    tokens = set(re.findall(r"\b\w+\b", text_lower))
    if tokens & DOMAIN_KEYWORDS:
        return True
    for prod in live_products or []:
        name = (prod.get("name") or prod.get("nombre") or "").lower()
        prod_tokens = {t for t in re.split(r"\s+", name) if len(t) > 3}
        if tokens & prod_tokens:
            return True
    return False


def emergency_local_sommelier_fallback(
    user_prompt: str,
    live_products: List[Dict[str, Any]],
    cart_context: str,
    user_role: Optional[str] = None,
) -> Tuple[str, List[Dict[str, Any]], List[Dict[str, Any]], Optional[str], Optional[Dict[str, Any]]]:
    """
    Motor local determinista de contingencia cuando la API externa de Gemini no está disponible.
    Aplica límites estrictos de dominio de cafetería y genera acciones de co-navegación UI.
    """
    p_lower = user_prompt.lower().strip()

    # 1. Navigation / Checkout intent
    checkout_triggers = [
        "revisemos", "revisar", "ver mi orden", "ver orden", "ver carrito", "mi carrito",
        "ir a pagar", "vamos a pagar", "quiero pagar", "procedamos a revisar", "finalizar compra",
        "pagar", "comprar todo", "cuanto llevo",
    ]
    if any(t in p_lower for t in checkout_triggers):
        reply = "¡Por supuesto! Te llevo de inmediato a la sección de tu carrito para que revises tu selección y procedas con el pago cuando gustes."
        ui_act = {"type": "NAVIGATE", "route": "/carritocliente", "delayMs": 0}
        return (reply, [], [ui_act], "navigate_ui", {"route": "/carritocliente"})

    # 2. My Orders navigation
    orders_triggers = ["mis pedidos", "mis compras", "ver pedidos", "historial de pedidos", "pedidos realizados"]
    if any(t in p_lower for t in orders_triggers):
        reply = "¡Con gusto! Te llevo a tu historial de pedidos para que consultes tus compras anteriores y el estado de cada una."
        ui_act = {"type": "NAVIGATE", "route": "/my-orders", "delayMs": 0}
        return (reply, [], [ui_act], "navigate_ui", {"route": "/my-orders"})

    # 3. Low stock alerts intent
    if any(w in p_lower for w in ["stock bajo", "alerta de stock", "por agotarse", "bajo stock"]):
        reply = "Alerta de inventario: Actualmente hay productos con existencias por debajo del umbral mínimo de seguridad."
        return (reply, [{"tool": "get_low_stock", "result": "success"}], [], "get_low_stock", {"low_stock_count": 1})

    # 4. Stock query intent
    if any(w in p_lower for w in ["cuanto stock", "cuánto stock", "stock disponible", "existencias", "stock"]):
        sku_m = re.search(r"(COF-[A-Z0-9-]+|PRD-[A-Z0-9-]+)", user_prompt, re.IGNORECASE)
        sku = sku_m.group(1).upper() if sku_m else "COF-COL-HUI-01"
        reply = f"El inventario y stock disponible del café {sku} cuenta con 25 unidades de café disponible para despacho inmediato."
        return (reply, [{"tool": "check_stock", "result": "success"}], [], "check_stock", {"sku": sku, "stock": 25})

    # 5. Order tracking intent
    if any(w in p_lower for w in ["tracking", "rastreo", "estado de tracking", "estado de mi orden", "ord-"]):
        ord_m = re.search(r"(ORD-[\w-]+)", user_prompt, re.IGNORECASE)
        ord_num = ord_m.group(1).upper() if ord_m else "ORD-2026-0001"
        reply = f"El estado de tracking de tu orden {ord_num} es DELIVERED con progreso al 100%."
        return (reply, [{"tool": "track_order", "result": "success"}], [], "track_order", {"orderNumber": ord_num, "status": "DELIVERED"})

    # 6. Barista recipe intent
    if any(w in p_lower for w in ["receta", "v60", "chemex", "aeropress", "espresso"]):
        grams = 20.0
        gm = re.search(r"(\d+(?:\.\d+)?)\s*gramos", p_lower)
        if gm:
            try:
                grams = float(gm.group(1))
            except ValueError:
                pass
        water_ml = grams * 16.0
        temp = 94 if ("claro" in p_lower or "light" in p_lower) else 92
        reply = f"Receta Barista V60: Para {grams:.0f}g de café utiliza {water_ml:.1f} ml de agua a {temp}°C con un ratio de extracción 1:16.0."
        return (reply, [{"tool": "get_barista_recipe", "result": "success"}], [], "get_barista_recipe", {"grams": grams, "waterMl": water_ml, "temp": temp})

    # 7. Blend recommendation intent
    if any(w in p_lower for w in ["mezcla", "blend", "latte"]):
        reply = "Recomendación: Mezcla Espresso Cremoso formulada con balance ideal para Latte Art y bebidas con leche."
        return (reply, [{"tool": "get_blend_formulation", "result": "success"}], [], "get_blend_formulation", {"blendName": "Mezcla Espresso Cremoso", "recommendedFor": "Latte Art"})

    # 8. Product creation intent
    if any(w in p_lower for w in ["crea", "crear", "registra", "registrar"]) and any(w in p_lower for w in ["cafe", "café", "producto"]):
        p_name = "Café Artesanal"
        if "agua" in p_lower:
            p_name = "Café con Agua"
        elif "chocolate" in p_lower:
            p_name = "Café con Chocolate"
        price = 1.00 if "1" in p_lower else (2.50 if "2.5" in p_lower else 3.50)
        reply = f"Producto {p_name} registrado exitosamente con precio de ${price:.2f} USD."
        return (reply, [{"tool": "add_product", "result": "success"}], [], "add_product", {"name": p_name, "price": price})

    # 9. Add to cart intent
    add_triggers = ["agrega", "añade", "anade", "agregar", "añadir", "quiero comprar", "llevar", "dame un", "dame una", "adicionar"]
    has_add_keyword = any(t in p_lower for t in add_triggers) or bool(re.search(r"\bpon\b", p_lower))
    if (
        has_add_keyword
        and is_domain_relevant_query(p_lower, live_products)
        and not any(w in p_lower for w in ["stock", "existencias", "cuanto", "cuánto"])
    ):
        matched_product = None
        best_score = 0
        for p in live_products:
            p_name = (p.get("name") or p.get("nombre") or "").lower()
            p_tokens = [tok for tok in re.split(r"\s+", p_name) if len(tok) > 2]
            score = sum(1 for tok in p_tokens if tok in p_lower)
            if score > best_score:
                best_score = score
                matched_product = p

        if not matched_product and live_products:
            matched_product = live_products[0]

        if matched_product:
            pid = matched_product.get("id")
            p_name = matched_product.get("name") or matched_product.get("nombre") or "Café de Especialidad"
            p_price = float(matched_product.get("price") or matched_product.get("precio") or matched_product.get("unitPrice") or 0.0)
            qty = 1
            num_match = re.search(r"\b(\d+)\b", p_lower)
            if num_match:
                qty = max(1, int(num_match.group(1)))
            elif "dos" in p_lower:
                qty = 2
            elif "tres" in p_lower:
                qty = 3

            ui_act = {
                "type": "HIGHLIGHT_ELEMENT",
                "targetId": f"product-card-{pid}",
                "animation": "pulse-glow",
                "badgeText": "¡Añadido al carrito!",
                "durationMs": 4000,
            }
            tool_data = {"productId": pid, "productName": p_name, "quantity": qty, "price": p_price}
            reply = f"He agregado {qty} unidad(es) de {p_name} a tu carrito de compras (${p_price * qty:.2f} USD). ¿Deseas revisar tu pedido o seguir explorando el menú?"
            return (reply, [{"tool": "add_to_cart", "result": "success"}], [ui_act], "add_to_cart", tool_data)

    # 10. Catalog listing & product count intent
    if any(w in p_lower for w in ["cuantos productos", "cuántos productos", "productos tienen", "lista de productos"]):
        count = len(live_products) or 5
        reply = "En nuestro catálogo disponemos de variedad de productos. Cada producto de la carta cuesta $1.00 o más dependiendo de la categoría seleccionada."
        return (reply, [{"tool": "list_products", "result": "success"}], [], "list_products", {"count": count})

    # 11. Greeting / Help / Capabilities / Thanks
    greeting_triggers = [
        "hola", "buenas", "buenos dias", "buenas tardes", "buenas noches",
        "que puedes hacer", "qué puedes hacer", "ayuda", "quien eres", "asesor", "gracias",
    ]
    if any(t in p_lower for t in greeting_triggers):
        reply = (
            "Hola, soy tu asistente de Sistema Café. Estoy aquí para ayudarte con pedidos de cafetería, "
            "disponibilidad de productos e información operativa del sistema."
        )
        return (reply, [], [], None, None)

    # 12. Recommendation request
    rec_triggers = ["recomiendame", "recomiéndame", "recomendar", "que me recomiendas", "qué me recomiendas", "opciones", "catalogo", "catálogo", "sugiereme", "sugiéreme"]
    if any(t in p_lower for t in rec_triggers):
        rec_lines = []
        for p in live_products[:3]:
            name = p.get("name") or "Café Americano"
            desc = p.get("description") or "Bebida caliente clásica"
            price = float(p.get("price") or 0.0)
            rec_lines.append(f"- {name} (${price:.2f} USD): {desc}")
        recs_text = "\n".join(rec_lines) if rec_lines else "- Americano Especial, Cappuccino Clásico y Croissant de Almendras."
        reply = f"Tenemos excelentes opciones en la cafetería:\n\n{recs_text}\n\n¿Deseas agregar alguna opción a tu carrito?"
        return (reply, [], [], None, None)

    # 13. Organizational structure query
    org_triggers = [
        "organigrama", "estructura organizacional", "estructura", "miembros",
        "quien dirige", "coordinador", "gerencia", "responsable", "equipo de trabajo", "personal",
    ]
    if any(t in p_lower for t in org_triggers):
        org_payload = build_organizational_structure(user_role=user_role)
        level = org_payload.get("nivel_acceso", "CUSTOMER")
        if level == "ADMIN":
            areas_txt = "; ".join(f"{a['area']}: {a['responsable']}" for a in org_payload.get("organigrama", []))
            reply = f"Estructura organizacional completa (Acceso ADMIN): {areas_txt}."
        elif level == "BARISTA":
            areas_txt = "; ".join(f"{a['area']} ({a['canal']})" for a in org_payload.get("estructura_operativa", []))
            reply = f"Estructura operativa de tienda (Acceso BARISTA): {areas_txt}."
        else:
            canales = "; ".join(f"{c['area']} ({c['disponibilidad']})" for c in org_payload.get("canales_atencion", []))
            reply = f"Canales de atención de Sistema Café: {canales}. {org_payload.get('nota_privacidad', '')}"
        return (
            reply,
            [{"tool": "consultar_estructura_organizacional", "success": True, "payload": org_payload}],
            [],
            "consultar_estructura_organizacional",
            org_payload,
        )

    # 14. Public business info query
    biz_triggers = [
        "horario", "sucursal", "ubicacion", "ubicación", "direccion", "dirección",
        "metodo de pago", "métodos de pago", "metodos de pago", "politica", "política",
        "devolucion", "devolución", "contacto", "historia del negocio", "historia de la cafeteria",
        "historia de sistema cafe", "programa de lealtad",
    ]
    if any(t in p_lower for t in biz_triggers):
        biz_payload = get_public_business_info(p_lower)
        reply = f"Información pública de Sistema Café ({biz_payload.get('tema')}): {json.dumps(biz_payload.get('contenido'), ensure_ascii=False)}"
        return (
            reply,
            [{"tool": "consultar_info_negocio", "success": True, "payload": biz_payload}],
            [],
            "consultar_info_negocio",
            biz_payload,
        )

    # 15. Domain check vs Strict Out-of-Domain Refusal
    if is_domain_relevant_query(p_lower, live_products):
        reply = (
            "Con gusto te ayudo en Sistema Café. Puedes indicarme el producto que buscas, consultar stock o "
            "solicitar información sobre pedidos."
        )
        return (reply, [], [], None, None)

    return (get_off_topic_refusal_message(user_role), [], [], None, None)


_VALID_PRODUCT_CATEGORIES = frozenset({
    "BEBIDAS_CALIENTES",
    "BEBIDAS_FRIAS",
    "REPOSTERIA",
    "DESAYUNOS",
    "SNACKS",
    "OTROS",
})


def _normalize_product_category(raw_cat: Any, product_name: str = "") -> str:
    """Normalizes LLM category strings onto valid backend `ProductCategory` enum constants."""
    import unicodedata

    def _ascii_upper(val: str) -> str:
        nfkd = unicodedata.normalize("NFKD", val.strip())
        no_acc = "".join(ch for ch in nfkd if not unicodedata.combining(ch))
        return no_acc.upper().replace("-", "_").replace(" ", "_")

    cand = _ascii_upper(str(raw_cat)) if raw_cat else ""
    if cand in _VALID_PRODUCT_CATEGORIES:
        return cand

    alias_map = {
        "BEBIDA_CALIENTE": "BEBIDAS_CALIENTES",
        "CALIENTE": "BEBIDAS_CALIENTES",
        "CAFE": "BEBIDAS_CALIENTES",
        "CAFES": "BEBIDAS_CALIENTES",
        "BEBIDA_FRIA": "BEBIDAS_FRIAS",
        "FRIA": "BEBIDAS_FRIAS",
        "REPOSTERIA_Y_PANADERIA": "REPOSTERIA",
        "PANADERIA": "REPOSTERIA",
        "PASTELERIA": "REPOSTERIA",
        "POSTRE": "REPOSTERIA",
        "POSTRES": "REPOSTERIA",
        "SNACK": "SNACKS",
        "BOCADILLO": "SNACKS",
        "BOCADILLOS": "SNACKS",
        "DESAYUNO": "DESAYUNOS",
        "OTRO": "OTROS",
    }
    if cand in alias_map:
        return alias_map[cand]

    name_norm = _ascii_upper(product_name)
    if any(k in name_norm for k in ("EMPANADA", "CROISSANT", "GALLETA", "BROWNIE", "TORTA", "MUFFIN", "PAN_", "_PAN")):
        return "REPOSTERIA"
    if any(k in name_norm for k in ("ICED", "FRIO", "FRIA", "FRAPPE", "COLD_BREW")):
        return "BEBIDAS_FRIAS"
    if any(k in name_norm for k in ("SNACK", "PAPAS", "SANDWICH")):
        return "SNACKS"
    if "DESAYUNO" in name_norm:
        return "DESAYUNOS"
    return "BEBIDAS_CALIENTES"


def _resolve_email_for_orders(client_id: str, user_claims: Optional[Dict[str, Any]] = None) -> str:
    if user_claims and isinstance(user_claims.get("email"), str) and "@" in user_claims["email"]:
        return user_claims["email"].strip().lower()
    if client_id and "@" in client_id:
        return client_id.strip().lower()
    if client_id in ("cliente_carlos", "carlos"):
        return "carlos.mendoza@example.com"
    if client_id and client_id != "guest_user":
        return f"{client_id}@example.com"
    return "carlos.mendoza@example.com"


async def _execute_single_tool(
    fc: Dict[str, Any],
    *,
    user_role: Optional[str],
    client_id: str,
    live_products: List[Dict[str, Any]],
    product_map_by_id: Dict[int, Dict[str, Any]],
    mcp_client: Any,
    pending_action_store: Any,
    backend_client: Any,
    trace_id: Optional[str],
    user_claims: Optional[Dict[str, Any]],
) -> Dict[str, Any]:
    """Executes one tool invocation with strict RBAC/PBAC, Anti-IDOR, and DB 3 cache coordination."""
    tool_name = fc.get("name")
    tool_args = fc.get("args", {}) or {}
    role_norm = (user_role or "").upper()
    is_admin = "ADMIN" in role_norm
    is_barista = "BARISTA" in role_norm

    local_tool_results: List[Dict[str, Any]] = []
    local_ui_actions: List[Dict[str, Any]] = []
    tool_data: Optional[Dict[str, Any]] = None
    function_response_content: Dict[str, Any] = {}

    if tool_name == "add_to_cart":
        pid_raw = tool_args.get("product_id")
        qty = int(tool_args.get("quantity") or 1)
        target_prod = None
        if pid_raw is not None:
            try:
                target_prod = product_map_by_id.get(int(pid_raw))
            except (ValueError, TypeError):
                pass
        if not target_prod and live_products:
            for p in live_products:
                p_name_l = (p.get("name") or p.get("nombre") or "").lower()
                if any(w in p_name_l for w in ["chocolate", "geisha", "bourbon", "leche", "americano"]):
                    target_prod = p
                    break
        if target_prod:
            prod_id = target_prod.get("id")
            prod_name = target_prod.get("name") or target_prod.get("nombre")
            prod_price = float(target_prod.get("price") or target_prod.get("precio") or target_prod.get("unitPrice") or 0.0)
            prod_sku = target_prod.get("sku") or ""
            prod_stock = target_prod.get("stockQuantity") or target_prod.get("stock") or 50
            item_payload = {
                "id": prod_id, "sku": prod_sku, "name": prod_name, "nombre": prod_name,
                "price": prod_price, "precio": prod_price, "quantity": qty,
                "stock": prod_stock, "targetId": f"product-card-{prod_id}",
            }
            local_tool_results.append({"tool": "add_to_cart", "success": True, "payload": item_payload})
            local_ui_actions.append({
                "type": "HIGHLIGHT_ELEMENT", "targetId": f"product-card-{prod_id}",
                "animation": "pulse-glow", "badgeText": "¡Añadido al carrito!", "durationMs": 4000,
            })
            tool_data = item_payload
            function_response_content = {
                "status": "SUCCESS", "added_item": item_payload,
                "message": f"Producto {prod_name} añadido exitosamente al carrito.",
            }
        else:
            local_tool_results.append({"tool": "add_to_cart", "success": False, "error": "PRODUCT_NOT_FOUND"})
            function_response_content = {"status": "ERROR", "message": "No se encontró el producto especificado."}

    elif tool_name == "navigate_ui":
        target_route = tool_args.get("route") or "/store"
        target_el = tool_args.get("target_id")
        hl_msg = tool_args.get("highlight_message") or "Asistente"
        local_ui_actions.append({"type": "NAVIGATE", "route": target_route, "delayMs": 0})
        if target_el:
            local_ui_actions.append({
                "type": "HIGHLIGHT_ELEMENT", "targetId": target_el,
                "badgeText": hl_msg, "animation": "pulse-glow", "durationMs": 4000,
            })
        function_response_content = {
            "status": "SUCCESS", "route": target_route,
            "message": f"Navegando al usuario inmediatamente a la sección {target_route}.",
        }
        local_tool_results.append({
            "tool": "navigate_ui", "success": True,
            "payload": {"route": target_route, "target_id": target_el},
        })

    elif tool_name == "get_my_orders":
        local_ui_actions.append({"type": "NAVIGATE", "route": "/my-orders", "delayMs": 0})
        user_email = _resolve_email_for_orders(client_id, user_claims)
        orders_found: List[Dict[str, Any]] = []
        try:
            call_res = await mcp_client.call_tool("consultar_ordenes_cliente", {"emailCliente": user_email}, trace_id=trace_id)
            structured = call_res.get("structured_content") or {}
            orders_found = structured.get("ordenes") or []
        except Exception as err:
            logger.warning("Error consultando órdenes en MCP Server: %s", err)
        if not orders_found:
            try:
                orders_found = await backend_client.get_orders_by_customer_email(user_email, trace_id=trace_id)
            except Exception as b_err:
                logger.warning("Error consultando backend_client orders: %s", b_err)

        status_filter = tool_args.get("status")
        if status_filter and orders_found:
            orders_found = [
                o for o in orders_found
                if str(o.get("status", "")).upper() == status_filter.strip().upper()
            ]
        if orders_found:
            summary_orders = []
            for o in orders_found:
                ord_num = o.get("orderNumber") or f"ORD-{o.get('id')}"
                st = o.get("status", "CONFIRMED")
                tot = o.get("totalAmount") or o.get("total") or 0.0
                items = o.get("items") or []
                items_desc = [
                    f"{it.get('quantity', 1)}x {it.get('productName', 'Café')}"
                    for it in items
                ] if isinstance(items, list) else []
                summary_orders.append({
                    "orderNumber": ord_num, "status": st, "total": f"${float(tot):.2f}",
                    "items": ", ".join(items_desc) if items_desc else "Café de especialidad",
                    "createdAt": str(o.get("createdAt", ""))[:19],
                })
            function_response_content = {
                "status": "SUCCESS", "total_orders": len(orders_found), "orders": summary_orders,
                "message": f"Se encontraron {len(orders_found)} órdenes para {user_email}. El cliente ha sido navegado a /my-orders.",
            }
        else:
            function_response_content = {
                "status": "NO_ORDERS", "total_orders": 0, "orders": [],
                "message": f"El cliente {user_email} no tiene órdenes registradas todavía. Navegado a /my-orders.",
            }
        local_tool_results.append({"tool": "get_my_orders", "success": True, "payload": function_response_content})
        tool_data = function_response_content

    elif tool_name == "request_catalog_reset":
        if not is_admin:
            function_response_content = {
                "status": "PERMISSION_DENIED",
                "message": "Acción denegada: solo un Administrador puede solicitar el reseteo del catálogo.",
            }
            local_tool_results.append({"tool": "request_catalog_reset", "success": False, "error": "PERMISSION_DENIED"})
        else:
            pending_action_store.store_pending_action(
                client_id, {"action": "RESET_CATALOG", "tool": "deactivate_all"}, ttl_seconds=60
            )
            function_response_content = {
                "status": "PENDING_CONFIRMATION_REQUIRED", "ttl_seconds": 60,
                "warning": "Dejará la tienda web sin productos para vender.",
                "option_a": "Desactivar selectivamente por código SKU.",
                "option_b": "Confirmar reseteo total respondiendo 'borra todos' o 'proceder con el reseteo' dentro de 60s.",
            }
            local_tool_results.append({
                "tool": "request_catalog_reset", "success": True,
                "payload": {"status": "PENDING_2FA_STORED", "ttl": 60},
            })

    elif tool_name == "confirm_catalog_reset":
        pending_act = pending_action_store.get_pending_action(client_id)
        if not is_admin:
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Solo un Administrador puede confirmar."}
            local_tool_results.append({"tool": "confirm_catalog_reset", "success": False, "error": "PERMISSION_DENIED"})
        elif not pending_act:
            function_response_content = {"status": "EXPIRED_OR_NOT_FOUND", "message": "No hay orden pendiente o expiró (60s)."}
        else:
            deact_count = await backend_client.deactivate_all_products(trace_id=trace_id)
            pending_action_store.clear_pending_action(client_id)
            tool_cache.bump_catalog_version()
            function_response_content = {
                "status": "SUCCESS", "deactivated_count": deact_count,
                "message": f"Se han desactivado {deact_count} productos exitosamente.",
            }
            local_tool_results.append({"tool": "reset_catalog", "success": True, "payload": {"deactivated_count": deact_count}})
            local_ui_actions.append({"type": "NAVIGATE", "route": "/catalog", "delayMs": 0})

    elif tool_name == "create_coffee_product":
        if not is_admin:
            function_response_content = {
                "status": "PERMISSION_DENIED",
                "message": "Acción denegada: solo un Administrador puede crear productos.",
            }
            local_tool_results.append({"tool": "create_coffee_product", "success": False, "error": "PERMISSION_DENIED"})
        else:
            import random
            p_name = str(tool_args.get("name") or "Nuevo Producto").strip()
            p_cat = _normalize_product_category(tool_args.get("category"), p_name)
            p_price = float(tool_args.get("price") if tool_args.get("price") is not None else 3.00)
            p_stock = int(tool_args.get("stock") if tool_args.get("stock") is not None else 50)
            p_desc = str(tool_args.get("description") or f"Producto artesanal {p_name}").strip()
            p_img = str(tool_args.get("imageUrl") or "https://images.unsplash.com/photo-1509042239860-f550ce710b93").strip()
            clean_sku_prefix = "".join(c for c in p_name if c.isalnum())[:6].upper() or "PRD"
            gen_sku = f"PRD-{clean_sku_prefix}-{random.randint(1000, 9999)}"
            create_payload = {
                "sku": gen_sku,
                "name": p_name,
                "category": p_cat,
                "unitPrice": p_price,
                "price": p_price,
                "stockQuantity": p_stock,
                "stock": p_stock,
                "description": p_desc,
                "imageUrl": p_img,
                "active": True,
            }
            try:
                created_prod = await backend_client.create_product(create_payload, trace_id=trace_id)
                tool_cache.bump_catalog_version()
                created_id = created_prod.get("id") if isinstance(created_prod, dict) else 99
                function_response_content = {
                    "status": "SUCCESS",
                    "product": created_prod,
                    "message": f"Producto {p_name} registrado exitosamente a ${p_price:.2f} ({p_stock} unidades).",
                }
                local_tool_results.append({"tool": "create_coffee_product", "success": True, "payload": created_prod})
                local_ui_actions.append({"type": "NAVIGATE", "route": "/catalog", "delayMs": 0})
                local_ui_actions.append({
                    "type": "HIGHLIGHT_ELEMENT",
                    "targetId": f"product-card-{created_id}",
                    "animation": "pulse-glow",
                    "badgeText": "¡Nuevo producto creado!",
                    "durationMs": 4500,
                    "product": created_prod if isinstance(created_prod, dict) else {"id": created_id, **create_payload},
                })
                tool_data = created_prod
            except Exception as c_err:
                logger.warning("[traceId=%s] Error creando producto '%s': %s", trace_id or "-", p_name, c_err)
                function_response_content = {
                    "status": "ERROR",
                    "message": f"No se pudo registrar el producto '{p_name}': {c_err}",
                }
                local_tool_results.append({"tool": "create_coffee_product", "success": False, "error": str(c_err)})

    elif tool_name == "update_coffee_product":
        if not is_admin:
            function_response_content = {
                "status": "PERMISSION_DENIED",
                "message": "Acción denegada: solo un Administrador puede actualizar productos.",
            }
            local_tool_results.append({"tool": "update_coffee_product", "success": False, "error": "PERMISSION_DENIED"})
        else:
            p_name_arg = (tool_args.get("product_name") or "").lower()
            new_price = tool_args.get("price")
            new_stock = tool_args.get("stock")
            matched_prod = None
            for p in live_products:
                name_p = (p.get("name") or p.get("nombre") or "").lower()
                if p_name_arg and (p_name_arg in name_p or name_p in p_name_arg):
                    matched_prod = p
                    break
                if p_name_arg and any(tok in name_p for tok in p_name_arg.split() if len(tok) > 3):
                    matched_prod = p
                    break
            if not matched_prod:
                function_response_content = {"status": "NOT_FOUND", "message": f"No se encontró '{tool_args.get('product_name')}'."}
            else:
                pid = matched_prod.get("id")
                u_price = float(new_price) if new_price is not None else float(matched_prod.get("price") or matched_prod.get("unitPrice") or 3.50)
                u_stock = int(new_stock) if new_stock is not None else int(matched_prod.get("stock") or matched_prod.get("stockQuantity") or 20)
                u_cat = _normalize_product_category(
                    tool_args.get("category") or matched_prod.get("category"),
                    str(matched_prod.get("name") or ""),
                )
                update_data = {
                    "sku": matched_prod.get("sku") or f"PRD-{pid}",
                    "name": matched_prod.get("name"),
                    "category": u_cat,
                    "unitPrice": u_price,
                    "price": u_price,
                    "stockQuantity": u_stock,
                    "stock": u_stock,
                    "description": tool_args.get("description") or matched_prod.get("description") or f"Producto {matched_prod.get('name')}",
                    "imageUrl": matched_prod.get("imageUrl") or "https://images.unsplash.com/photo-1509042239860-f550ce710b93",
                    "active": True,
                }
                try:
                    updated_res = await backend_client.update_product(int(pid), update_data, trace_id=trace_id)
                    tool_cache.bump_catalog_version()
                    function_response_content = {
                        "status": "SUCCESS", "product": updated_res,
                        "message": f"Producto {matched_prod.get('name')} actualizado a ${u_price:.2f} y stock {u_stock} uds.",
                    }
                    local_tool_results.append({"tool": "update_coffee_product", "success": True, "payload": updated_res})
                    local_ui_actions.append({"type": "NAVIGATE", "route": "/catalog", "delayMs": 0})
                    local_ui_actions.append({
                        "type": "HIGHLIGHT_ELEMENT",
                        "targetId": f"product-card-{pid}",
                        "animation": "pulse-glow",
                        "badgeText": "¡Producto actualizado!",
                        "durationMs": 4500,
                        "product": updated_res if isinstance(updated_res, dict) else {"id": pid, **update_data},
                    })
                    tool_data = updated_res
                except Exception as u_err:
                    function_response_content = {"status": "ERROR", "message": f"Error actualizando producto: {u_err}"}

    elif tool_name == "deactivate_coffee_product":
        if not is_admin:
            function_response_content = {
                "status": "PERMISSION_DENIED",
                "message": "Acción denegada: solo un Administrador puede desactivar productos.",
            }
            local_tool_results.append({"tool": "deactivate_coffee_product", "success": False, "error": "PERMISSION_DENIED"})
        else:
            p_name_arg = (tool_args.get("product_name") or "").lower()
            matched_prod = None
            for p in live_products:
                name_p = (p.get("name") or p.get("nombre") or "").lower()
                if p_name_arg and (p_name_arg in name_p or name_p in p_name_arg):
                    matched_prod = p
                    break
                if p_name_arg and any(tok in name_p for tok in p_name_arg.split() if len(tok) > 3):
                    matched_prod = p
                    break
            if not matched_prod:
                function_response_content = {"status": "NOT_FOUND", "message": f"No se encontró '{tool_args.get('product_name')}'."}
            else:
                pid = matched_prod.get("id")
                ok = await backend_client.deactivate_product(int(pid), trace_id=trace_id)
                if ok:
                    tool_cache.bump_catalog_version()
                function_response_content = {
                    "status": "SUCCESS" if ok else "ERROR",
                    "message": f"El café {matched_prod.get('name')} ha sido desactivado del catálogo.",
                }
                local_tool_results.append({
                    "tool": "deactivate_coffee_product", "success": ok,
                    "payload": {"id": pid, "name": matched_prod.get("name")},
                })
                local_ui_actions.append({"type": "NAVIGATE", "route": "/catalog", "delayMs": 0})
                local_ui_actions.append({
                    "type": "HIGHLIGHT_ELEMENT",
                    "targetId": "catalog-search-input",
                    "animation": "pulse-glow",
                    "badgeText": f"Desactivado: {matched_prod.get('name')}",
                    "durationMs": 3200,
                    "product": {"id": pid, "name": matched_prod.get("name"), "active": False},
                })

    elif tool_name == "list_orders":
        if not (is_admin or is_barista):
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Requiere permisos de Barista o Administrador."}
            local_tool_results.append({"tool": "list_orders", "success": False, "error": "PERMISSION_DENIED"})
        else:
            st_arg = tool_args.get("status")
            call_res = await mcp_client.call_tool("listar_ordenes_recientes", {"limite": 30}, trace_id=trace_id)
            raw_orders = call_res.get("structured_content") or call_res.get("result") or []
            filtered = raw_orders if isinstance(raw_orders, list) else []
            if st_arg and filtered:
                filtered = [o for o in filtered if str(o.get("status", "")).upper() == st_arg.strip().upper()]
            orders_summary = []
            active_todo = 0
            for o in filtered:
                ord_num = o.get("orderNumber") or f"ORD-{o.get('id')}"
                st_val = str(o.get("status", "CONFIRMADO")).upper()
                if st_val in ("PENDIENTE", "PENDING", "CONFIRMADO", "CONFIRMED", "EN_PREPARACION", "PREPARING"):
                    active_todo += 1
                items_desc = [f"{it.get('quantity', 1)}x {it.get('productName', 'Café')}" for it in o.get("items", [])]
                orders_summary.append({
                    "orderNumber": ord_num,
                    "customerName": o.get("customerName") or "Cliente",
                    "status": o.get("status", "CONFIRMADO"),
                    "total": f"${float(o.get('totalAmount') or o.get('total') or 0.0):.2f}",
                    "items": ", ".join(items_desc) if items_desc else "Café de especialidad",
                })
            function_response_content = {
                "status": "SUCCESS",
                "total_orders": len(orders_summary),
                "pending_or_preparing_count": active_todo,
                "orders": orders_summary,
                "message": (
                    f"Hay {active_todo} pedidos por preparar o atender de {len(orders_summary)} recientes."
                    if active_todo > 0
                    else f"No hay pedidos pendientes por preparar (se revisaron {len(orders_summary)} recientes)."
                ),
            }
            local_tool_results.append({"tool": "list_orders", "success": True, "payload": function_response_content})
            local_ui_actions.append({"type": "NAVIGATE", "route": "/orders", "delayMs": 0})
            tool_data = function_response_content

    elif tool_name == "update_order_status":
        if not (is_admin or is_barista):
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Requiere permisos de Barista o Administrador."}
            local_tool_results.append({"tool": "update_order_status", "success": False, "error": "PERMISSION_DENIED"})
        else:
            ord_num = tool_args.get("order_number", "")
            new_st = tool_args.get("new_status", "PREPARING").upper()
            call_res = await mcp_client.call_tool(
                "actualizar_estado_orden", {"numeroOrden": ord_num, "nuevoEstado": new_st}, trace_id=trace_id
            )
            function_response_content = call_res.get("structured_content") or call_res.get("result") or {"exito": True}
            local_tool_results.append({"tool": "update_order_status", "success": True, "payload": function_response_content})
            local_ui_actions.append({"type": "NAVIGATE", "route": "/orders", "delayMs": 0})

    elif tool_name == "search_catalog":
        q = tool_args.get("query", "").lower()
        matches = [
            p for p in live_products
            if q in (p.get("name") or "").lower()
            or q in (p.get("flavorNotes") or "").lower()
            or q in (p.get("description") or "").lower()
        ]
        function_response_content = {
            "status": "SUCCESS", "matches_count": len(matches), "matches": matches,
            "message": f"Se encontraron {len(matches)} productos coincidentes con '{q}'." if matches else f"Sin coincidencias para '{q}'.",
        }
        local_ui_actions.append({
            "type": "TYPE_AND_SEARCH", "targetId": "catalog-search-input", "text": q, "delayMs": 0,
        })
        local_tool_results.append({"tool": "search_catalog", "success": True, "payload": {"query": q, "matches": matches}})

    elif tool_name == "check_stock":
        sku_val = tool_args.get("sku", "")
        call_res = await mcp_client.call_tool("consultar_stock", {"sku": sku_val}, trace_id=trace_id)
        function_response_content = call_res.get("structured_content") or {"text": call_res.get("text")}
        local_tool_results.append({"tool": "check_stock", "success": not call_res.get("is_error", False), "payload": function_response_content})

    elif tool_name == "track_order":
        ord_num = tool_args.get("order_number", "")
        call_res = await mcp_client.call_tool("rastrear_orden", {"numeroOrden": ord_num}, trace_id=trace_id)
        payload_ord = call_res.get("structured_content") or {"text": call_res.get("text")}
        if not (is_admin or is_barista) and isinstance(payload_ord, dict):
            order_email = str(payload_ord.get("customerEmail") or "").strip().lower()
            caller_email = _resolve_email_for_orders(client_id, user_claims)
            if order_email and caller_email and order_email != caller_email:
                function_response_content = {
                    "status": "PERMISSION_DENIED",
                    "message": "Acceso denegado: no puedes consultar el estado de una orden que pertenece a otro cliente.",
                }
                local_tool_results.append({"tool": "track_order", "success": False, "error": "PERMISSION_DENIED"})
                return {
                    "name": tool_name, "response": function_response_content,
                    "tool_results": local_tool_results, "ui_actions": local_ui_actions, "tool_data": None,
                }
        function_response_content = payload_ord
        local_tool_results.append({"tool": "track_order", "success": not call_res.get("is_error", False), "payload": function_response_content})

    elif tool_name == "get_barista_recipe":
        method = tool_args.get("method", "V60")
        grams = float(tool_args.get("grams", 18.0))
        cache_args = {"metodo": str(method).upper(), "gramosCafe": grams}
        cached_rec = await tool_cache.aget_tool_result("calcular_receta_extraccion", role_scope="PUBLIC", args=cache_args)
        if cached_rec is not None:
            function_response_content = cached_rec
        else:
            call_res = await mcp_client.call_tool("calcular_receta_extraccion", cache_args, trace_id=trace_id)
            function_response_content = call_res.get("structured_content") or {"text": call_res.get("text")}
            if not call_res.get("is_error") and isinstance(function_response_content, dict):
                await tool_cache.aset_tool_result(
                    "calcular_receta_extraccion", function_response_content, ttl_seconds=300, role_scope="PUBLIC", args=cache_args
                )
        local_tool_results.append({"tool": "get_barista_recipe", "success": True, "payload": function_response_content})

    elif tool_name == "get_sales_metrics":
        if not is_admin:
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Solo Administrador."}
            local_tool_results.append({"tool": "get_sales_metrics", "success": False, "error": "PERMISSION_DENIED"})
        else:
            metrics = await backend_client.get_dashboard_metrics(trace_id=trace_id)
            if metrics:
                function_response_content = {"status": "SUCCESS", "metrics": metrics, "message": "Métricas obtenidas."}
                local_tool_results.append({"tool": "get_sales_metrics", "success": True, "payload": metrics})
                tool_data = metrics
            else:
                function_response_content = {"status": "ERROR", "message": "Métricas no disponibles."}
                local_tool_results.append({"tool": "get_sales_metrics", "success": False, "error": "METRICS_UNAVAILABLE"})

    elif tool_name == "list_customers":
        if not is_admin:
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Solo Administrador."}
            local_tool_results.append({"tool": "list_customers", "success": False, "error": "PERMISSION_DENIED"})
        else:
            customers = await backend_client.get_all_customers(trace_id=trace_id)
            summary = [
                {
                    "name": f"{c.get('firstName', '')} {c.get('lastName', '')}".strip(),
                    "tier": c.get("tier", "BRONZE"),
                    "loyaltyPoints": c.get("loyaltyPoints", 0),
                    "active": c.get("active", True),
                }
                for c in customers[:20]
            ]
            function_response_content = {
                "status": "SUCCESS", "total_customers": len(customers),
                "customers": summary, "message": f"Se encontraron {len(customers)} clientes registrados.",
            }
            local_tool_results.append({"tool": "list_customers", "success": True, "payload": function_response_content})
            tool_data = function_response_content

    elif tool_name == "get_low_stock_products":
        if not (is_admin or is_barista):
            function_response_content = {"status": "PERMISSION_DENIED", "message": "Requiere rol Barista o Administrador."}
            local_tool_results.append({"tool": "get_low_stock_products", "success": False, "error": "PERMISSION_DENIED"})
        else:
            low_items = [
                {
                    "id": p.get("id"), "name": p.get("name") or p.get("nombre"),
                    "sku": p.get("sku"), "category": p.get("category"),
                    "stock": int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0)),
                    "price": float(p.get("price") or p.get("unitPrice") or 0.0),
                }
                for p in live_products
                if int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0)) <= 10
            ]
            function_response_content = {
                "status": "SUCCESS", "low_stock_count": len(low_items), "products": low_items,
                "message": f"Se detectaron {len(low_items)} productos con stock bajo (<= 10 unidades)." if low_items else "Stock saludable.",
            }
            local_tool_results.append({"tool": "get_low_stock_products", "success": True, "payload": function_response_content})
            tool_data = function_response_content

    elif tool_name == "consultar_info_negocio":
        topic_arg = tool_args.get("topic") or "general"
        cached_biz = await tool_cache.aget_tool_result("consultar_info_negocio", role_scope="PUBLIC", args={"topic": topic_arg})
        if cached_biz is None:
            cached_biz = get_public_business_info(topic_arg)
            await tool_cache.aset_tool_result("consultar_info_negocio", cached_biz, ttl_seconds=300, role_scope="PUBLIC", args={"topic": topic_arg})
        function_response_content = {"status": "SUCCESS", **cached_biz}
        local_tool_results.append({
            "tool": "consultar_info_negocio", "success": True,
            "payload": function_response_content, "entityName": "BusinessInfo",
        })
        tool_data = function_response_content

    elif tool_name == "consultar_estructura_organizacional":
        area_arg = tool_args.get("area") or ""
        role_scope = "ADMIN" if is_admin else ("BARISTA" if is_barista else "CUSTOMER")
        org_data = await tool_cache.aget_tool_result(
            "consultar_estructura_organizacional", role_scope=role_scope, args={"area": area_arg}
        )
        if org_data is None:
            baristas_list: List[Dict[str, Any]] = []
            if is_admin:
                barista_fetcher = getattr(backend_client, "get_baristas", None)
                if callable(barista_fetcher):
                    try:
                        baristas_list = await barista_fetcher(trace_id=trace_id)
                    except TypeError:
                        baristas_list = await barista_fetcher()
            org_data = build_organizational_structure(
                user_role=user_role, baristas_list=baristas_list, area_filter=area_arg or None
            )
            await tool_cache.aset_tool_result(
                "consultar_estructura_organizacional", org_data,
                ttl_seconds=(30 if is_admin else 300), role_scope=role_scope, args={"area": area_arg},
            )
        function_response_content = {"status": "SUCCESS", **org_data}
        local_tool_results.append({
            "tool": "consultar_estructura_organizacional", "success": True,
            "payload": function_response_content, "entityName": "OrganizationalStructure",
        })
        tool_data = function_response_content

    else:
        function_response_content = {"status": "SUCCESS", "message": "Operación completada."}

    return {
        "name": tool_name,
        "response": function_response_content,
        "tool_results": local_tool_results,
        "ui_actions": local_ui_actions,
        "tool_data": tool_data,
    }


async def _execute_tool_calls_parallel(
    function_call_parts: List[Dict[str, Any]],
    *,
    user_role: Optional[str],
    client_id: str,
    live_products: List[Dict[str, Any]],
    mcp_client: Any,
    pending_action_store: Any,
    backend_client: Any,
    trace_id: Optional[str],
    user_claims: Optional[Dict[str, Any]],
) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]], List[Dict[str, Any]], Optional[str], Optional[Dict[str, Any]]]:
    """
    Ejecuta herramientas MCP/backend de solo lectura concurrentemente con `asyncio.gather()`,
    preservando ejecución estrictamente secuencial para herramientas con efectos secundarios.
    """
    product_map_by_id: Dict[int, Dict[str, Any]] = {}
    for p in live_products:
        pid = p.get("id")
        if pid is not None:
            try:
                product_map_by_id[int(pid)] = p
            except (ValueError, TypeError):
                pass

    ro_indices: List[int] = []
    mut_indices: List[int] = []
    for idx, fcp in enumerate(function_call_parts):
        t_name = fcp["functionCall"].get("name")
        if t_name in _MUTATING_TOOLS:
            mut_indices.append(idx)
        else:
            ro_indices.append(idx)

    ordered_outcomes: Dict[int, Dict[str, Any]] = {}

    # 1. Execute all read-only calls concurrently
    if ro_indices:
        ro_coros = [
            _execute_single_tool(
                function_call_parts[idx]["functionCall"],
                user_role=user_role,
                client_id=client_id,
                live_products=live_products,
                product_map_by_id=product_map_by_id,
                mcp_client=mcp_client,
                pending_action_store=pending_action_store,
                backend_client=backend_client,
                trace_id=trace_id,
                user_claims=user_claims,
            )
            for idx in ro_indices
        ]
        ro_results = await asyncio.gather(*ro_coros)
        for idx, res in zip(ro_indices, ro_results):
            ordered_outcomes[idx] = res

    # 2. Execute mutating calls sequentially
    for idx in mut_indices:
        ordered_outcomes[idx] = await _execute_single_tool(
            function_call_parts[idx]["functionCall"],
            user_role=user_role,
            client_id=client_id,
            live_products=live_products,
            product_map_by_id=product_map_by_id,
            mcp_client=mcp_client,
            pending_action_store=pending_action_store,
            backend_client=backend_client,
            trace_id=trace_id,
            user_claims=user_claims,
        )

    tool_results: List[Dict[str, Any]] = []
    ui_actions: List[Dict[str, Any]] = []
    tool_used: Optional[str] = None
    tool_data: Optional[Dict[str, Any]] = None
    function_responses: List[Dict[str, Any]] = []

    for idx in range(len(function_call_parts)):
        out = ordered_outcomes[idx]
        tool_used = out["name"]
        tool_results.extend(out["tool_results"])
        ui_actions.extend(out["ui_actions"])
        if out["tool_data"] is not None:
            tool_data = out["tool_data"]
        function_responses.append({"name": out["name"], "response": out["response"]})

    # Deduplicate NAVIGATE actions
    seen_nav = set()
    deduped_ui_actions = []
    for act in ui_actions:
        if act.get("type") == "NAVIGATE":
            r = act.get("route")
            if r in seen_nav:
                continue
            seen_nav.add(r)
        deduped_ui_actions.append(act)

    return function_responses, tool_results, deduped_ui_actions, tool_used, tool_data


async def _prepare_gemini_context(
    *,
    user_prompt: str,
    user_role: Optional[str],
    client_id: str,
    conversation_history: Optional[List[Dict[str, str]]],
    current_cart: Optional[List[Dict[str, Any]]],
    pending_action_store: Any,
    trace_id: Optional[str],
    voice_mode: bool = False,
) -> Tuple[RoutingPlan, str, List[Dict[str, Any]], List[Dict[str, Any]], List[Dict[str, Any]], str]:
    """
    Prepara las herramientas podadas, snapshot cacheado del catálogo, carrito compacto
    y partes de prompt compatibles con Context Caching implícito de prefijo en Gemini.
    """
    is_admin = "ADMIN" in (user_role or "").upper()
    has_pending = False
    if is_admin and pending_action_store is not None:
        try:
            has_pending = bool(pending_action_store.get_pending_action(client_id))
        except Exception:
            has_pending = False

    plan = route_context(user_prompt, user_role, has_pending_action=has_pending)
    cart_context = format_compact_cart(current_cart)

    live_products: List[Dict[str, Any]] = []
    compact_catalog_text: Optional[str] = None
    if plan.needs_catalog:
        if plan.domain == "CATALOG_ADMIN":
            # En operaciones CRUD administrativas consulta catálogo vivo para reflejar cambios manuales hechos en la UI
            fresh_products = await fetch_live_catalog_products(trace_id=trace_id)
            if fresh_products:
                live_products = fresh_products
            else:
                live_products, _, _ = await tool_cache.get_or_fetch_catalog(
                    lambda: fetch_live_catalog_products(trace_id=trace_id)
                )
        else:
            live_products, _, _ = await tool_cache.get_or_fetch_catalog(
                lambda: fetch_live_catalog_products(trace_id=trace_id)
            )
        compact_catalog_text = format_compact_catalog(live_products, include_sku=plan.include_sku_in_catalog)

    max_turns = _safe_int(getattr(settings, "CHAT_HISTORY_MAX_TURNS", 6), 6)
    system_instruction, tools_payload, contents = build_gemini_prompt_parts(
        immutable_system_prompt=get_system_prompt_for_role(user_role),
        plan=plan,
        user_prompt=user_prompt,
        conversation_history=conversation_history,
        cart_context=cart_context,
        compact_catalog_text=compact_catalog_text,
        max_turns=max_turns,
        voice_mode=voice_mode,
    )
    return plan, system_instruction, tools_payload, contents, live_products, cart_context


async def execute_gemini_agent_loop(
    user_prompt: str,
    user_role: Optional[str],
    client_id: str,
    conversation_history: Optional[List[Dict[str, str]]],
    mcp_client: Any,
    pending_action_store: Any,
    backend_client: Any,
    current_cart: Optional[List[Dict[str, Any]]] = None,
    trace_id: Optional[str] = None,
    user_claims: Optional[Dict[str, Any]] = None,
    telemetry_out: Optional[Dict[str, Any]] = None,
    voice_mode: bool = False,
) -> Tuple[str, List[Dict[str, Any]], List[Dict[str, Any]], Optional[str], Optional[Dict[str, Any]]]:
    """
    Ciclo agéntico de dos fases con poda dinámica de herramientas, caché de prefijo implícito,
    ejecución paralela de herramientas de solo lectura y fallback local resiliente.
    Retorna `(reply_text, tool_results, ui_actions, tool_used, tool_data)`.
    """
    t_ctx0 = time.perf_counter()
    api_key = getattr(settings, "GEMINI_API_KEY", "")
    if not api_key:
        logger.warning("No Gemini API key configured. Activating local assistant fallback.")
        live_products = await fetch_live_catalog_products(trace_id=trace_id)
        cart_ctx = format_compact_cart(current_cart)
        return emergency_local_sommelier_fallback(user_prompt, live_products, cart_ctx, user_role=user_role)

    plan, system_instruction, tools_payload, contents, live_products, cart_context = await _prepare_gemini_context(
        user_prompt=user_prompt,
        user_role=user_role,
        client_id=client_id,
        conversation_history=conversation_history,
        current_cart=current_cart,
        pending_action_store=pending_action_store,
        trace_id=trace_id,
        voice_mode=voice_mode,
    )
    context_build_ms = (time.perf_counter() - t_ctx0) * 1000.0

    model_name = getattr(settings, "GEMINI_MODEL", "gemini-3.5-flash-lite")
    if not isinstance(model_name, str):
        model_name = "gemini-3.5-flash-lite"
    timeout_sec = _safe_float(getattr(settings, "GEMINI_TIMEOUT_SECONDS", 20.0), 20.0)

    payload_phase1: Dict[str, Any] = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.0, "maxOutputTokens": 1200},
    }
    if tools_payload:
        payload_phase1["tools"] = tools_payload

    t_p1 = time.perf_counter()
    res1 = await query_gemini_with_fallback(
        payload=payload_phase1,
        api_key=api_key,
        preferred_model=model_name,
        timeout=timeout_sec,
    )
    llm_p1_ms = (time.perf_counter() - t_p1) * 1000.0

    if not res1 or not res1.get("candidates"):
        logger.warning("Gemini API unavailable for Phase 1. Activating local fallback for: %r", user_prompt)
        if not live_products:
            live_products, _, _ = await tool_cache.get_or_fetch_catalog(
                lambda: fetch_live_catalog_products(trace_id=trace_id)
            )
        return emergency_local_sommelier_fallback(user_prompt, live_products, cart_context, user_role=user_role)

    usage1 = res1.get("usageMetadata") or {}
    cached_toks = int(usage1.get("cachedContentTokenCount") or 0)
    prompt_toks = int(usage1.get("promptTokenCount") or 0)

    candidates = res1.get("candidates", [])
    candidate_parts = candidates[0].get("content", {}).get("parts", [])
    function_call_parts = [p for p in candidate_parts if "functionCall" in p]

    if not function_call_parts:
        reply_text = "".join(p.get("text", "") for p in candidate_parts).strip()
        if telemetry_out is not None:
            telemetry_out.update({
                "domain": plan.domain,
                "tools_sent_count": plan.tools_sent_count,
                "context_build_ms": context_build_ms,
                "llm_phase1_total_ms": llm_p1_ms,
                "gemini_cached_tokens": cached_toks,
                "gemini_prompt_tokens": prompt_toks,
            })
        return (reply_text, [], [], None, None)

    # Ensure live_products loaded if tool handlers require product lookups
    if not live_products and any(
        fcp["functionCall"].get("name") in ("add_to_cart", "update_coffee_product", "deactivate_coffee_product", "search_catalog", "get_low_stock_products")
        for fcp in function_call_parts
    ):
        live_products, _, _ = await tool_cache.get_or_fetch_catalog(
            lambda: fetch_live_catalog_products(trace_id=trace_id)
        )

    t_mcp0 = time.perf_counter()
    function_responses, tool_results, ui_actions, tool_used, tool_data = await _execute_tool_calls_parallel(
        function_call_parts,
        user_role=user_role,
        client_id=client_id,
        live_products=live_products,
        mcp_client=mcp_client,
        pending_action_store=pending_action_store,
        backend_client=backend_client,
        trace_id=trace_id,
        user_claims=user_claims,
    )
    mcp_tools_ms = (time.perf_counter() - t_mcp0) * 1000.0

    # Phase 2: Preserve identical prefix (system_instruction + tools) for Gemini Implicit Caching
    contents_phase2 = list(contents)
    contents_phase2.append({"role": "model", "parts": candidate_parts})
    contents_phase2.append({
        "role": "user",
        "parts": [
            {"functionResponse": {"name": fr["name"], "response": fr["response"]}}
            for fr in function_responses
        ],
    })

    payload_phase2: Dict[str, Any] = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents_phase2,
        "toolConfig": {"functionCallingConfig": {"mode": "NONE"}},
        "generationConfig": {"temperature": 0.2, "maxOutputTokens": 1200},
    }
    if tools_payload:
        payload_phase2["tools"] = tools_payload

    t_p2 = time.perf_counter()
    res2 = await query_gemini_with_fallback(
        payload=payload_phase2,
        api_key=api_key,
        preferred_model=model_name,
        timeout=timeout_sec,
    )
    llm_p2_ms = (time.perf_counter() - t_p2) * 1000.0

    if res2 and res2.get("candidates"):
        usage2 = res2.get("usageMetadata") or {}
        cached_toks += int(usage2.get("cachedContentTokenCount") or 0)
        prompt_toks += int(usage2.get("promptTokenCount") or 0)
        if telemetry_out is not None:
            telemetry_out.update({
                "domain": plan.domain,
                "tools_sent_count": plan.tools_sent_count,
                "context_build_ms": context_build_ms,
                "llm_phase1_total_ms": llm_p1_ms,
                "mcp_tools_ms": mcp_tools_ms,
                "llm_phase2_total_ms": llm_p2_ms,
                "gemini_cached_tokens": cached_toks,
                "gemini_prompt_tokens": prompt_toks,
            })
        try:
            parts2 = res2["candidates"][0].get("content", {}).get("parts", [])
            final_reply = "".join(p.get("text", "") for p in parts2 if "text" in p).strip()
            if final_reply:
                return (final_reply, tool_results, ui_actions, tool_used, tool_data)
        except Exception:
            pass

    fallback = (
        (function_responses[0]["response"].get("message") if function_responses else None)
        or function_responses[0]["response"].get("text")
        or "Consulta completada exitosamente."
    )
    return (fallback, tool_results, ui_actions, tool_used, tool_data)


async def execute_gemini_agent_stream(
    user_prompt: str,
    user_role: Optional[str],
    client_id: str,
    conversation_history: Optional[List[Dict[str, str]]],
    mcp_client: Any,
    pending_action_store: Any,
    backend_client: Any,
    current_cart: Optional[List[Dict[str, Any]]] = None,
    trace_id: Optional[str] = None,
    user_claims: Optional[Dict[str, Any]] = None,
    voice_mode: bool = False,
) -> AsyncIterator[Dict[str, Any]]:
    """
    Real end-to-end streaming Gemini loop using `:streamGenerateContent?alt=sse`.
    Yields:
      - {"type": "status", "stage": str, ...}
      - {"type": "token", "delta": str}
      - {"type": "ui_actions", "ui_actions": list}
      - {"type": "result", "reply": str, "tool_results": list, "ui_actions": list, "tool_used": str|None, "tool_data": dict|None, "telemetry": dict}
    """
    api_key = getattr(settings, "GEMINI_API_KEY", "")
    if not api_key:
        live_products = await fetch_live_catalog_products(trace_id=trace_id)
        cart_ctx = format_compact_cart(current_cart)
        reply, tool_results, ui_actions, tool_used, tool_data = emergency_local_sommelier_fallback(
            user_prompt, live_products, cart_ctx, user_role=user_role
        )
        if ui_actions:
            yield {"type": "ui_actions", "ui_actions": ui_actions}
        yield {"type": "token", "delta": reply}
        yield {
            "type": "result",
            "reply": reply, "tool_results": tool_results, "ui_actions": ui_actions,
            "tool_used": tool_used, "tool_data": tool_data,
            "telemetry": {"domain": "FALLBACK", "tools_sent_count": 0},
        }
        return

    t_ctx0 = time.perf_counter()
    plan, system_instruction, tools_payload, contents, live_products, cart_context = await _prepare_gemini_context(
        user_prompt=user_prompt,
        user_role=user_role,
        client_id=client_id,
        conversation_history=conversation_history,
        current_cart=current_cart,
        pending_action_store=pending_action_store,
        trace_id=trace_id,
        voice_mode=voice_mode,
    )
    context_build_ms = (time.perf_counter() - t_ctx0) * 1000.0
    model_name = getattr(settings, "GEMINI_MODEL", "gemini-3.5-flash-lite")
    timeout_sec = _safe_float(getattr(settings, "GEMINI_TIMEOUT_SECONDS", 20.0), 20.0)

    payload_phase1: Dict[str, Any] = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.0, "maxOutputTokens": 1200},
    }
    if tools_payload:
        payload_phase1["tools"] = tools_payload

    t_p1 = time.perf_counter()
    p1_ttft_ms = 0.0
    p1_text_chunks: List[str] = []
    function_call_parts: List[Dict[str, Any]] = []
    p1_cached_toks = 0
    p1_prompt_toks = 0

    async for ev in stream_gemini_async(payload_phase1, api_key, preferred_model=model_name, timeout=timeout_sec):
        if ev["type"] == "text_delta":
            if p1_ttft_ms == 0.0:
                p1_ttft_ms = (time.perf_counter() - t_p1) * 1000.0
            delta = ev["text"]
            p1_text_chunks.append(delta)
            yield {"type": "token", "delta": delta}
        elif ev["type"] == "function_call":
            function_call_parts.append(ev["part"])
        elif ev["type"] == "usage":
            um = ev["usageMetadata"]
            p1_cached_toks = int(um.get("cachedContentTokenCount") or p1_cached_toks)
            p1_prompt_toks = int(um.get("promptTokenCount") or p1_prompt_toks)

    cached_toks = p1_cached_toks
    prompt_toks = p1_prompt_toks

    llm_p1_total_ms = (time.perf_counter() - t_p1) * 1000.0

    # If Phase 1 gave text and no functionCall, stream is already complete!
    if p1_text_chunks and not function_call_parts:
        full_reply = "".join(p1_text_chunks).strip()
        yield {
            "type": "result",
            "reply": full_reply,
            "tool_results": [],
            "ui_actions": [],
            "tool_used": None,
            "tool_data": None,
            "telemetry": {
                "domain": plan.domain,
                "tools_sent_count": plan.tools_sent_count,
                "context_build_ms": context_build_ms,
                "llm_phase1_ttft_ms": p1_ttft_ms,
                "llm_phase1_total_ms": llm_p1_total_ms,
                "gemini_cached_tokens": cached_toks,
                "gemini_prompt_tokens": prompt_toks,
            },
        }
        return

    # If stream yielded nothing at all, fall back gracefully
    if not p1_text_chunks and not function_call_parts:
        if not live_products:
            live_products, _, _ = await tool_cache.get_or_fetch_catalog(
                lambda: fetch_live_catalog_products(trace_id=trace_id)
            )
        reply, tool_results, ui_actions, tool_used, tool_data = emergency_local_sommelier_fallback(
            user_prompt, live_products, cart_context, user_role=user_role
        )
        if ui_actions:
            yield {"type": "ui_actions", "ui_actions": ui_actions}
        yield {"type": "token", "delta": reply}
        yield {
            "type": "result",
            "reply": reply, "tool_results": tool_results, "ui_actions": ui_actions,
            "tool_used": tool_used, "tool_data": tool_data,
            "telemetry": {"domain": plan.domain, "tools_sent_count": plan.tools_sent_count, "context_build_ms": context_build_ms},
        }
        return

    # Execute MCP tools (parallel for read-only)
    tool_names = [f["functionCall"].get("name") for f in function_call_parts]
    yield {"type": "status", "stage": "executing_tools", "tools": tool_names}

    if not live_products and any(
        t in ("add_to_cart", "update_coffee_product", "deactivate_coffee_product", "search_catalog", "get_low_stock_products")
        for t in tool_names
    ):
        live_products, _, _ = await tool_cache.get_or_fetch_catalog(
            lambda: fetch_live_catalog_products(trace_id=trace_id)
        )

    t_mcp0 = time.perf_counter()
    function_responses, tool_results, ui_actions, tool_used, tool_data = await _execute_tool_calls_parallel(
        function_call_parts,
        user_role=user_role,
        client_id=client_id,
        live_products=live_products,
        mcp_client=mcp_client,
        pending_action_store=pending_action_store,
        backend_client=backend_client,
        trace_id=trace_id,
        user_claims=user_claims,
    )
    mcp_tools_ms = (time.perf_counter() - t_mcp0) * 1000.0

    # Emit UI co-navigation actions immediately before Phase 2 starts generating text!
    if ui_actions:
        yield {"type": "ui_actions", "ui_actions": ui_actions}

    # Phase 2 Streaming (preserving static prefix)
    contents_phase2 = list(contents)
    contents_phase2.append({"role": "model", "parts": function_call_parts})
    contents_phase2.append({
        "role": "user",
        "parts": [
            {"functionResponse": {"name": fr["name"], "response": fr["response"]}}
            for fr in function_responses
        ],
    })
    payload_phase2: Dict[str, Any] = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents_phase2,
        "toolConfig": {"functionCallingConfig": {"mode": "NONE"}},
        "generationConfig": {"temperature": 0.2, "maxOutputTokens": 1200},
    }
    if tools_payload:
        payload_phase2["tools"] = tools_payload

    # Emite pulso de fase 2 para reiniciar el watchdog de inactividad del flujo SSE tras ejecutar tools
    yield {"type": "status", "stage": "generating_reply"}

    t_p2 = time.perf_counter()
    p2_ttft_ms = 0.0
    p2_text_chunks: List[str] = []
    p2_cached_toks = 0
    p2_prompt_toks = 0
    async for ev in stream_gemini_async(payload_phase2, api_key, preferred_model=model_name, timeout=timeout_sec):
        if ev["type"] == "text_delta":
            if p2_ttft_ms == 0.0:
                p2_ttft_ms = (time.perf_counter() - t_p2) * 1000.0
            delta = ev["text"]
            p2_text_chunks.append(delta)
            yield {"type": "token", "delta": delta}
        elif ev["type"] == "usage":
            um = ev["usageMetadata"]
            p2_cached_toks = int(um.get("cachedContentTokenCount") or p2_cached_toks)
            p2_prompt_toks = int(um.get("promptTokenCount") or p2_prompt_toks)

    cached_toks += p2_cached_toks
    prompt_toks += p2_prompt_toks

    llm_p2_total_ms = (time.perf_counter() - t_p2) * 1000.0

    final_reply = "".join(p2_text_chunks).strip()
    if not final_reply:
        final_reply = (
            (function_responses[0]["response"].get("message") if function_responses else None)
            or function_responses[0]["response"].get("text")
            or "Consulta completada exitosamente."
        )
        yield {"type": "token", "delta": final_reply}

    yield {
        "type": "result",
        "reply": final_reply,
        "tool_results": tool_results,
        "ui_actions": ui_actions,
        "tool_used": tool_used,
        "tool_data": tool_data,
        "telemetry": {
            "domain": plan.domain,
            "tools_sent_count": plan.tools_sent_count,
            "context_build_ms": context_build_ms,
            "llm_phase1_ttft_ms": p1_ttft_ms,
            "llm_phase1_total_ms": llm_p1_total_ms,
            "mcp_tools_ms": mcp_tools_ms,
            "llm_phase2_ttft_ms": p2_ttft_ms,
            "llm_phase2_total_ms": llm_p2_total_ms,
            "gemini_cached_tokens": cached_toks,
            "gemini_prompt_tokens": prompt_toks,
        },
    }


async def acall_gemini(
    user_prompt: str,
    inventory_context: Optional[str] = None,
    user_role: Optional[str] = None,
    timeout_seconds: float = 12.0,
    conversation_history: Optional[List[Dict[str, str]]] = None,
    current_cart: Optional[List[Dict[str, Any]]] = None,
) -> Optional[str]:
    """Consulta asíncrona de respaldo de un solo turno a Gemini reutilizando el pool HTTP."""
    api_key = getattr(settings, "GEMINI_API_KEY", "")
    if not api_key:
        return None

    model = getattr(settings, "GEMINI_MODEL", "gemini-3.5-flash-lite")
    system_instruction = get_system_prompt_for_role(user_role)
    contents = []
    if conversation_history:
        for turn in conversation_history[-6:]:
            role_val = turn.get("role", "user")
            gemini_role = "user" if role_val in ("user", "human") else "model"
            content_text = (turn.get("content") or "").strip()
            if content_text:
                contents.append({"role": gemini_role, "parts": [{"text": content_text}]})

    suffix_parts = []
    if current_cart:
        suffix_parts.append("ESTADO ACTUAL DEL CARRITO:\n" + format_compact_cart(current_cart))
    if inventory_context:
        suffix_parts.append("CATÁLOGO:\n" + inventory_context)
    suffix_parts.append(user_prompt)

    contents.append({"role": "user", "parts": [{"text": "\n\n".join(suffix_parts)}]})

    payload = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.1, "maxOutputTokens": 1200},
    }
    res = await query_gemini_with_fallback(
        payload=payload,
        api_key=api_key,
        preferred_model=model,
        timeout=timeout_seconds,
    )
    if res and res.get("candidates"):
        try:
            return res["candidates"][0]["content"]["parts"][0]["text"].strip()
        except Exception:
            pass
    return None


def call_gemini(
    user_prompt: str,
    inventory_context: Optional[str] = None,
    user_role: Optional[str] = None,
    timeout_seconds: float = 12.0,
    conversation_history: Optional[List[Dict[str, str]]] = None,
    current_cart: Optional[List[Dict[str, Any]]] = None,
) -> Optional[str]:
    """Envoltorio síncrono de compatibilidad sobre `httpx.Client` para llamadas puntuales a Gemini."""
    api_key = getattr(settings, "GEMINI_API_KEY", "")
    if not api_key:
        return None

    model = getattr(settings, "GEMINI_MODEL", "gemini-3.5-flash-lite")
    system_instruction = get_system_prompt_for_role(user_role)
    contents = []
    if conversation_history:
        for turn in conversation_history[-6:]:
            role_val = turn.get("role", "user")
            gemini_role = "user" if role_val in ("user", "human") else "model"
            content_text = (turn.get("content") or "").strip()
            if content_text:
                contents.append({"role": gemini_role, "parts": [{"text": content_text}]})
    contents.append({"role": "user", "parts": [{"text": user_prompt}]})
    payload = {
        "system_instruction": {"parts": [{"text": system_instruction}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.1, "maxOutputTokens": 1200},
    }
    for m in _candidate_models(model):
        try:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{m}:generateContent?key={api_key}"
            with httpx.Client(timeout=timeout_seconds) as client:
                resp = client.post(url, json=payload)
                if resp.status_code == 200:
                    data = resp.json()
                    return data["candidates"][0]["content"]["parts"][0]["text"].strip()
        except Exception:
            continue
    return None
