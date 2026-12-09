"""
Despachador determinista Fast-Path (< 250 ms) para intenciones inequívocas de alta frecuencia.
Ejecuta herramientas MCP o lecturas en Redis DB 3 de forma directa aplicando RBAC/PBAC, Anti-IDOR
y co-navegación UI exacta sin requerir dos viajes completos al LLM Gemini.
Cualquier consulta ambigua, multi-paso o de recomendación compleja retorna `None` para pasar a Gemini.
"""

from dataclasses import dataclass, field
import logging
import re
from typing import Any, Callable, Coroutine, Dict, List, Optional, Tuple

from mcp_service.business_knowledge import build_organizational_structure, get_public_business_info
from mcp_service.config import settings
from mcp_service.memory.semantic_cache import strip_accents
from mcp_service.memory.tool_cache import tool_cache

logger = logging.getLogger("mcp-fast-path")

# Señales léxicas de complejidad o mutación que SIEMPRE delegan el turno al LLM Gemini
_COMPLEX_SIGNALS: Tuple[str, ...] = (
    "y ademas", "y tambien", "y luego", "compara", "diferencia", "mejor opcion",
    "que me recomiendas", "recomiendame", "sugiereme", "para acompañar", "maridaje",
    "por que", "explicame", "explica", "como funciona", "crea ", "crear ",
    "actualiza", "actualizar", "modifica", "elimina", "desactiva", "resetea",
    "cancela", "pasa la orden", "cambia el estado",
)

_SKU_REGEX = re.compile(r"\b((?:PRD|COF|CAF)-[A-Z0-9-]+)\b", re.IGNORECASE)
_ORD_REGEX = re.compile(r"\b(ORD-[A-Z0-9-]+)\b", re.IGNORECASE)
_METHOD_REGEX = re.compile(r"\b(v60|chemex|aeropress|espresso|prensa\s+francesa)\b", re.IGNORECASE)
_GRAMS_REGEX = re.compile(r"(\d+(?:[.,]\d+)?)\s*(?:g|gr|gramos)\b", re.IGNORECASE)


@dataclass
class FastPathResult:
    """Resultado estructurado producido por una ruta rápida determinista (`try_fast_path`)."""
    reply: str
    tool_results: List[Dict[str, Any]] = field(default_factory=list)
    ui_actions: List[Dict[str, Any]] = field(default_factory=list)
    tool_used: Optional[str] = None
    tool_data: Optional[Dict[str, Any]] = None
    confidence: float = 1.0


def _resolve_customer_email(client_id: str, user_claims: Optional[Dict[str, Any]] = None) -> str:
    """Obtiene el correo del cliente desde los claims JWT o fallback seguro de demo."""
    if user_claims and isinstance(user_claims.get("email"), str) and "@" in user_claims["email"]:
        return user_claims["email"].strip().lower()
    if client_id and "@" in client_id:
        return client_id.strip().lower()
    if client_id in ("cliente_carlos", "carlos"):
        return "carlos.mendoza@example.com"
    if client_id and client_id != "guest_user":
        return f"{client_id}@example.com"
    return "carlos.mendoza@example.com"


def _format_business_info_reply(biz_payload: Dict[str, Any]) -> str:
    """Formatea la respuesta textual de horarios, métodos de pago, políticas o lealtad desde `business_knowledge`."""
    tema = biz_payload.get("tema", "general")
    contenido = biz_payload.get("contenido")

    if tema == "horarios" and isinstance(contenido, list):
        lines = ["Nuestras sucursales y horarios de atención son:"]
        for s in contenido:
            lines.append(
                f"- {s.get('sucursal')}: {s.get('direccion')} | "
                f"{s.get('horario_semana')} | {s.get('horario_fin_de_semana')}"
            )
        return "\n".join(lines)

    if tema == "pagos" and isinstance(contenido, list):
        lines = ["Aceptamos los siguientes métodos de pago en Sistema Café:"]
        lines.extend(f"- {m}" for m in contenido)
        return "\n".join(lines)

    if tema == "lealtad" and isinstance(contenido, list):
        lines = ["Nuestro programa de lealtad cuenta con cuatro niveles de beneficios:"]
        for row in contenido:
            lines.append(f"- {row.get('nivel')} ({row.get('rango_puntos')}): {row.get('beneficio')}")
        return "\n".join(lines)

    if tema == "politicas" and isinstance(contenido, dict):
        lines = ["Estas son nuestras políticas principales en Sistema Café:"]
        labels = {
            "compras_y_cuenta": "Compras y cuenta",
            "devoluciones_y_garantia": "Devoluciones y garantía",
            "cancelaciones": "Cancelaciones",
            "facturacion": "Facturación",
        }
        for k, v in contenido.items():
            lines.append(f"- {labels.get(k, k)}: {v}")
        return "\n".join(lines)

    if tema == "contacto" and isinstance(contenido, dict):
        return (
            f"Puedes contactarnos por {contenido.get('canal_web')}, al correo "
            f"{contenido.get('correo')} o al teléfono {contenido.get('telefono')}. "
            f"{contenido.get('atencion')}."
        )

    if tema == "historia" and isinstance(contenido, dict):
        return f"{contenido.get('nombre')}: {contenido.get('eslogan')}. {contenido.get('historia')}"

    # General summary
    if isinstance(contenido, dict):
        emp = contenido.get("empresa", {})
        sucs = contenido.get("sucursales_y_horarios", [])
        suc_str = "; ".join(f"{s.get('sucursal')} ({s.get('horario_semana')})" for s in sucs)
        return (
            f"{emp.get('nombre', 'Sistema Café')}: {emp.get('historia', '')}\n"
            f"Sucursales: {suc_str}.\n"
            f"Contacto: {contenido.get('contacto', {}).get('correo', 'atencion@sistemacafe.local')}."
        )
    return "Información pública de Sistema Café consultada correctamente."


def _format_org_reply(org_payload: Dict[str, Any]) -> str:
    """Formatea la estructura organizacional adaptada al nivel de permiso del usuario (`ADMIN`/`BARISTA`/`CUSTOMER`)."""
    level = org_payload.get("nivel_acceso", "CUSTOMER")
    if level == "ADMIN":
        areas = org_payload.get("organigrama", [])
        lines = ["Estructura organizacional completa de Sistema Café (Acceso ADMIN):"]
        for a in areas:
            lines.append(f"- {a.get('area')}: {a.get('responsable')} ({a.get('alcance')})")
        baristas = org_payload.get("baristas_activos", [])
        if baristas:
            names = ", ".join(
                f"{b.get('username')} ({'activo' if b.get('enabled') else 'inactivo'})"
                for b in baristas
            )
            lines.append(f"Baristas registrados ({len(baristas)}): {names}.")
        else:
            lines.append("Baristas activos registrados: 0.")
        return "\n".join(lines)

    if level == "BARISTA":
        ops = org_payload.get("estructura_operativa", [])
        lines = ["Estructura operativa de tienda (Acceso BARISTA):"]
        for a in ops:
            lines.append(f"- {a.get('area')} [{a.get('canal')}]: {a.get('funciones')}")
        if org_payload.get("nota_privacidad"):
            lines.append(org_payload["nota_privacidad"])
        return "\n".join(lines)

    canales = org_payload.get("canales_atencion", [])
    lines = ["Canales de atención de Sistema Café:"]
    for c in canales:
        lines.append(f"- {c.get('area')} ({c.get('disponibilidad')}): {c.get('descripcion')}")
    if org_payload.get("nota_privacidad"):
        lines.append(org_payload["nota_privacidad"])
    return "\n".join(lines)


def _adapt_reply_for_voice(reply: str, voice_mode: bool) -> str:
    """Convierte listas con viñetas del Fast-Path en prosa hablada fluida y natural cuando `voice_mode` está activo."""
    if not voice_mode or not reply:
        return reply
    lines = [ln.strip() for ln in reply.split("\n") if ln.strip()]
    if not lines:
        return ""
    spoken_parts: List[str] = []
    for idx, ln in enumerate(lines):
        is_bullet = bool(re.match(r"^\s*[-•*+]\s+", ln))
        cleaned = re.sub(r"^\s*[-•*+]\s+", "", ln).strip()
        if not cleaned:
            continue
        # Si la línea anterior terminaba en ':' (introducción a lista), unir con coma para evitar corte seco
        if is_bullet and spoken_parts and spoken_parts[-1].endswith(":"):
            spoken_parts[-1] = spoken_parts[-1][:-1] + ","
        if idx < len(lines) - 1 and is_bullet and cleaned[-1] not in ".!?:;":
            cleaned += ","
        elif cleaned[-1] not in ".!?:;":
            cleaned += "."
        spoken_parts.append(cleaned)
    result = " ".join(spoken_parts)
    if result and result[-1] not in ".!?":
        result += "."
    return result


async def try_fast_path(
    *,
    user_prompt: str,
    user_role: Optional[str],
    client_id: str,
    current_cart: Optional[List[Dict[str, Any]]],
    mcp_client: Any,
    backend_client: Any,
    catalog_fetcher: Callable[[], Coroutine[Any, Any, List[Dict[str, Any]]]],
    trace_id: str,
    user_claims: Optional[Dict[str, Any]] = None,
    has_history: bool = False,
    voice_mode: bool = False,
) -> Optional[FastPathResult]:
    """Punto de entrada público de Fast-Path: ejecuta coincidencia determinista y adapta a voz si aplica."""
    res = await _try_fast_path_inner(
        user_prompt=user_prompt,
        user_role=user_role,
        client_id=client_id,
        current_cart=current_cart,
        mcp_client=mcp_client,
        backend_client=backend_client,
        catalog_fetcher=catalog_fetcher,
        trace_id=trace_id,
        user_claims=user_claims,
        has_history=has_history,
    )
    if res is not None and voice_mode:
        res.reply = _adapt_reply_for_voice(res.reply, voice_mode=True)
    return res


async def _try_fast_path_inner(
    *,
    user_prompt: str,
    user_role: Optional[str],
    client_id: str,
    current_cart: Optional[List[Dict[str, Any]]],
    mcp_client: Any,
    backend_client: Any,
    catalog_fetcher: Callable[[], Coroutine[Any, Any, List[Dict[str, Any]]]],
    trace_id: str,
    user_claims: Optional[Dict[str, Any]] = None,
    has_history: bool = False,
) -> Optional[FastPathResult]:
    """
    Evalúa en < 250 ms si la petición coincide inequívocamente con una consulta directa.
    Retorna `None` cuando el turno requiere razonamiento generativo completo en Gemini.
    """
    if not settings.FAST_PATH_ENABLED:
        return None
    if not user_prompt or len(user_prompt.strip()) < 2:
        return None

    clean = user_prompt.strip()
    norm = strip_accents(clean.lower())
    role_up = (user_role or "ROLE_CUSTOMER").strip().upper()
    is_admin = "ADMIN" in role_up
    is_barista = "BARISTA" in role_up
    is_staff = is_admin or is_barista

    # Defer complex, comparative, or mutating queries to Gemini
    if any(sig in norm for sig in _COMPLEX_SIGNALS):
        return None

    # 0. Guard against truncated/incomplete spoken queries ending in a dangling connector/article
    dangling_connectors = frozenset({
        "de", "del", "el", "la", "los", "las", "un", "una", "unos", "unas",
        "para", "por", "con", "en", "a", "al",
    })
    words = norm.split()
    if words and (words[-1] in dangling_connectors or norm in ("precio", "stock", "busca", "buscar", "agrega", "anade")):
        has_known_item = any(
            w in norm for w in (
                "americano", "cappuccino", "latte", "espresso", "mocha", "croissant",
                "galleta", "pan", "chocolate", "brownie", "v60", "chemex", "aeropress",
                "prd-", "cof-", "caf-", "ord-",
            )
        )
        if not has_known_item:
            if any(w in norm for w in ("precio", "cuesta", "cuestan", "vale", "valen")):
                return FastPathResult(
                    reply="Claro, ¿de qué producto de nuestro menú te gustaría conocer el precio?",
                    tool_results=[],
                    ui_actions=[],
                    tool_used="clarify_incomplete_query",
                    tool_data={"incomplete": True, "topic": "precio"},
                    confidence=0.99,
                )
            if any(w in norm for w in ("stock", "existencias", "inventario", "quedan", "queda")):
                return FastPathResult(
                    reply="Con gusto reviso las existencias, ¿de qué producto o código deseas consultar el stock?",
                    tool_results=[],
                    ui_actions=[],
                    tool_used="clarify_incomplete_query",
                    tool_data={"incomplete": True, "topic": "stock"},
                    confidence=0.99,
                )
            if any(w in norm for w in ("agrega", "agregar", "anade", "anadir", "quiero llevar", "comprar")):
                return FastPathResult(
                    reply="Claro, ¿qué bebida o producto deseas agregar a tu carrito?",
                    tool_results=[],
                    ui_actions=[],
                    tool_used="clarify_incomplete_query",
                    tool_data={"incomplete": True, "topic": "carrito"},
                    confidence=0.99,
                )
            if any(w in norm for w in ("busca", "buscar", "muestrame", "filtrar")):
                return FastPathResult(
                    reply="Con gusto te ayudo a buscar en el menú, ¿qué producto o categoría quieres ver?",
                    tool_results=[],
                    ui_actions=[],
                    tool_used="clarify_incomplete_query",
                    tool_data={"incomplete": True, "topic": "busqueda"},
                    confidence=0.99,
                )

    # 0b. Pure short greetings (< 5ms, zero LLM round-trip)
    norm_alpha = re.sub(r"[^a-z\s]", "", norm).strip()
    pure_greetings = frozenset({
        "hola", "buenos dias", "buenas tardes", "buenas noches",
        "hey", "que tal", "como estas", "hola que tal",
        "hola buenos dias", "hola buenas tardes", "hola buenas noches",
    })
    if norm_alpha in pure_greetings:
        if is_admin:
            greet_reply = "¡Hola! ¿Cómo va todo? Dime si quieres revisar el inventario, las ventas de hoy o algún pedido."
        elif is_barista:
            greet_reply = "¡Hola! ¿Qué tal va el turno en barra? ¿Revisamos los pedidos que hay por hacer o checamos algún producto?"
        else:
            greet_reply = "¡Hola! Qué gusto saludarte por aquí. ¿Qué te provoca hoy de nuestro menú de café y repostería?"
        return FastPathResult(
            reply=greet_reply,
            tool_results=[],
            ui_actions=[],
            tool_used=None,
            tool_data=None,
            confidence=0.99,
        )

    # 1. Organizational structure query (strict role filtering + DB 3 cache)
    org_triggers = (
        "organigrama", "estructura organizacional", "quien dirige",
        "coordinador de ti", "gerencia general", "equipo de trabajo",
        "estructura de la empresa", "estructura del equipo",
    )
    if any(t in norm for t in org_triggers) or (
        "estructura" in norm and any(w in norm for w in ("cafe", "sistema", "empresa", "personal", "equipo"))
    ):
        role_scope = "ADMIN" if is_admin else ("BARISTA" if is_barista else "CUSTOMER")
        cached_org = await tool_cache.aget_tool_result(
            "consultar_estructura_organizacional",
            role_scope=role_scope,
            args={"area": ""},
        )
        if cached_org is not None:
            org_payload = cached_org
        else:
            baristas_list: List[Dict[str, Any]] = []
            if is_admin:
                cached_baristas = await tool_cache.aget_tool_result("baristas_list", role_scope="ADMIN")
                if isinstance(cached_baristas, list):
                    baristas_list = cached_baristas
                else:
                    fetcher = getattr(backend_client, "get_baristas", None)
                    if callable(fetcher):
                        try:
                            baristas_list = await fetcher(trace_id=trace_id)
                        except TypeError:
                            baristas_list = await fetcher()
                        if baristas_list:
                            await tool_cache.aset_tool_result("baristas_list", baristas_list, ttl_seconds=60, role_scope="ADMIN")
            org_payload = build_organizational_structure(
                user_role=user_role,
                baristas_list=baristas_list,
            )
            ttl = 30 if is_admin else 300
            await tool_cache.aset_tool_result(
                "consultar_estructura_organizacional",
                org_payload,
                ttl_seconds=ttl,
                role_scope=role_scope,
                args={"area": ""},
            )

        payload_with_status = {"status": "SUCCESS", **org_payload}
        return FastPathResult(
            reply=_format_org_reply(org_payload),
            tool_results=[{
                "tool": "consultar_estructura_organizacional",
                "success": True,
                "payload": payload_with_status,
                "entityName": "OrganizationalStructure",
            }],
            ui_actions=[],
            tool_used="consultar_estructura_organizacional",
            tool_data=payload_with_status,
            confidence=0.98,
        )

    # 2. Public business info query (horarios, sucursales, pagos, políticas, lealtad, contacto, historia)
    biz_triggers = (
        "horario", "horarios", "sucursal", "sucursales", "ubicacion", "donde estan", "donde quedan",
        "direccion", "metodo de pago", "metodos de pago", "formas de pago", "aceptan tarjeta",
        "politica", "politicas", "devolucion", "devoluciones", "garantia", "cancelacion",
        "facturacion", "programa de lealtad", "informacion de membresia", "beneficios de lealtad",
        "niveles de lealtad", "contacto", "telefono", "correo de atencion", "historia del negocio",
        "historia de sistema cafe", "historia de la cafeteria", "cuando abren", "a que hora abren",
    )
    if any(t in norm for t in biz_triggers) and not any(w in norm for w in ("mis puntos", "mi orden", "stock", "precio")):
        cached_biz = await tool_cache.aget_tool_result("consultar_info_negocio", role_scope="PUBLIC", args={"topic": norm})
        if cached_biz is None:
            biz_payload = get_public_business_info(norm)
            await tool_cache.aset_tool_result(
                "consultar_info_negocio",
                biz_payload,
                ttl_seconds=300,
                role_scope="PUBLIC",
                args={"topic": norm},
            )
        else:
            biz_payload = cached_biz
        payload_with_status = {"status": "SUCCESS", **biz_payload}
        return FastPathResult(
            reply=_format_business_info_reply(biz_payload),
            tool_results=[{
                "tool": "consultar_info_negocio",
                "success": True,
                "payload": payload_with_status,
                "entityName": "BusinessInfo",
            }],
            ui_actions=[],
            tool_used="consultar_info_negocio",
            tool_data=payload_with_status,
            confidence=0.97,
        )

    # 3. Direct Cart / Checkout Navigation
    cart_nav_triggers = (
        "revisemos el pedido", "ver mi carrito", "llevame al carrito", "ir al carrito",
        "vamos a pagar", "quiero pagar", "finalizar compra", "ver que llevo",
        "que tengo en mi carrito", "cuanto llevo gastado", "revisar mi orden",
    )
    if any(t in norm for t in cart_nav_triggers):
        if current_cart:
            items_txt = ", ".join(
                f"{int(i.get('quantity') or 1)}x {i.get('name') or 'Producto'}"
                for i in current_cart
            )
            total = sum(int(i.get("quantity") or 1) * float(i.get("price") or 0) for i in current_cart)
            reply = (
                f"Te llevo a tu carrito de compras. Actualmente llevas: {items_txt} "
                f"(total parcial: ${total:.2f} USD)."
            )
        else:
            reply = "Te llevo a tu carrito de compras. Actualmente está vacío (0 productos); puedes agregar bebidas o repostería desde el menú."
        return FastPathResult(
            reply=reply,
            tool_results=[{"tool": "navigate_ui", "success": True, "payload": {"route": "/carritocliente"}}],
            ui_actions=[{"type": "NAVIGATE", "route": "/carritocliente", "delayMs": 0}],
            tool_used="navigate_ui",
            tool_data={"route": "/carritocliente"},
            confidence=0.96,
        )

    # 4. Customer My Orders + Co-navigation
    my_orders_triggers = (
        "mis pedidos", "ver todos mis pedidos", "llevame a mis pedidos",
        "mis compras", "historial de pedidos", "consultar el estado de mi pedido",
    )
    if any(t in norm for t in my_orders_triggers) and not _ORD_REGEX.search(clean):
        user_email = _resolve_customer_email(client_id, user_claims)
        orders_found: List[Dict[str, Any]] = []
        try:
            call_res = await mcp_client.call_tool(
                "consultar_ordenes_cliente", {"emailCliente": user_email}, trace_id=trace_id
            )
            structured = call_res.get("structured_content") or {}
            orders_found = structured.get("ordenes") or []
        except Exception:
            pass
        if not orders_found:
            try:
                orders_found = await backend_client.get_orders_by_customer_email(user_email, trace_id=trace_id)
            except Exception:
                orders_found = []

        if orders_found:
            lines = [f"He abierto tu historial de pedidos ({len(orders_found)} encontrados):"]
            for o in orders_found[:5]:
                ord_num = o.get("orderNumber") or f"ORD-{o.get('id')}"
                st = o.get("status", "CONFIRMED")
                tot = float(o.get("totalAmount") or o.get("total") or 0.0)
                lines.append(f"- {ord_num}: estado {st}, total ${tot:.2f} USD")
            reply = "\n".join(lines)
        else:
            reply = "Te llevo a tu panel de Mis Pedidos. Aún no registras órdenes completadas en el sistema."

        payload = {"status": "SUCCESS" if orders_found else "NO_ORDERS", "total_orders": len(orders_found)}
        return FastPathResult(
            reply=reply,
            tool_results=[{"tool": "get_my_orders", "success": True, "payload": payload}],
            ui_actions=[{"type": "NAVIGATE", "route": "/my-orders", "delayMs": 0}],
            tool_used="get_my_orders",
            tool_data=payload,
            confidence=0.95,
        )

    # 4b. Staff Orders / Comandas Summary (< 200ms)
    staff_orders_triggers = (
        "pedidos por hacer", "pedidos para hacer", "pedidos pendientes",
        "pedidos en preparacion", "comandas pendientes", "comandas activas",
        "cuantos pedidos", "que pedidos hay", "que pedidos tengo", "pedidos tengo",
        "ver pedidos pendientes", "pedidos en marcha",
    )
    if is_staff and any(t in norm for t in staff_orders_triggers) and not _ORD_REGEX.search(clean):
        try:
            call_res = await mcp_client.call_tool("listar_ordenes_recientes", {"limite": 50}, trace_id=trace_id)
            raw_orders = call_res.get("structured_content") or call_res.get("result") or []
        except Exception:
            raw_orders = []
        orders_list = raw_orders if isinstance(raw_orders, list) else []

        pending_or_confirmed = []
        preparing = []
        ready = []
        for o in orders_list:
            st_up = str(o.get("status") or "").strip().upper()
            if st_up in ("PENDIENTE", "PENDING", "CONFIRMADO", "CONFIRMED"):
                pending_or_confirmed.append(o)
            elif st_up in ("EN_PREPARACION", "PREPARING"):
                preparing.append(o)
            elif st_up in ("LISTO", "READY", "READY_FOR_PICKUP"):
                ready.append(o)

        todo_orders = pending_or_confirmed + preparing
        if "en preparacion" in norm:
            if preparing:
                sample = ", ".join(
                    f"#{o.get('orderNumber') or o.get('id')} ({o.get('customerName') or 'Cliente'})"
                    for o in preparing[:4]
                )
                reply = f"Ahora mismo hay {len(preparing)} pedido(s) en preparación: {sample}."
            else:
                reply = (
                    f"No hay ninguno en preparación justo ahora, aunque tienes {len(pending_or_confirmed)} por empezar."
                    if pending_or_confirmed
                    else "No hay pedidos en preparación en este momento."
                )
        else:
            if todo_orders:
                parts = []
                if pending_or_confirmed:
                    parts.append(f"{len(pending_or_confirmed)} por empezar")
                if preparing:
                    parts.append(f"{len(preparing)} en preparación")
                if ready:
                    parts.append(f"{len(ready)} listos para entregar")
                resumen = " y ".join(parts) if len(parts) <= 2 else f"{', '.join(parts[:-1])} y {parts[-1]}"
                top = ", ".join(
                    f"#{o.get('orderNumber') or o.get('id')} ({o.get('customerName') or 'Cliente'})"
                    for o in todo_orders[:3]
                )
                reply = (
                    f"Tienes {len(todo_orders)} pedidos para hacer en barra ({resumen}). "
                    f"Los más próximos son: {top}."
                )
            elif ready:
                reply = f"Ya no tienes pedidos por preparar, solo quedan {len(ready)} listos para entregar."
            else:
                reply = "¡Todo despejado en barra! No tienes pedidos pendientes por preparar ahora mismo."

        payload = {
            "status": "SUCCESS",
            "todo_count": len(todo_orders),
            "pending_or_confirmed": len(pending_or_confirmed),
            "preparing": len(preparing),
            "ready": len(ready),
        }
        return FastPathResult(
            reply=reply,
            tool_results=[{"tool": "list_orders", "success": True, "payload": payload}],
            ui_actions=[{"type": "NAVIGATE", "route": "/orders", "delayMs": 0}],
            tool_used="list_orders",
            tool_data=payload,
            confidence=0.96,
        )

    # 5. Exact Order Tracking by ORD-XXXX code (with Anti-IDOR check for customers)
    ord_match = _ORD_REGEX.search(clean)
    if ord_match and any(w in norm for w in ("estado", "tracking", "rastreo", "rastrear", "donde esta", "ord-")):
        ord_num = ord_match.group(1).upper()
        call_res = await mcp_client.call_tool("rastrear_orden", {"numeroOrden": ord_num}, trace_id=trace_id)
        if not call_res.get("is_error") and isinstance(call_res.get("structured_content"), dict):
            data = call_res["structured_content"]
            order_email = str(data.get("customerEmail") or "").strip().lower()
            caller_email = _resolve_customer_email(client_id, user_claims)
            # Anti-IDOR enforcement for customer role
            if not is_staff and order_email and caller_email and order_email != caller_email:
                return FastPathResult(
                    reply="Por privacidad, solo puedo mostrarte el detalle de tus propios pedidos y no el de otras personas.",
                    tool_results=[{"tool": "track_order", "success": False, "error": "PERMISSION_DENIED"}],
                    ui_actions=[],
                    tool_used="track_order",
                    tool_data={"status": "PERMISSION_DENIED", "orderNumber": ord_num},
                    confidence=0.99,
                )
            st = data.get("status", "NO_ENCONTRADA")
            prog = data.get("progressPercentage", 0)
            eta = data.get("estimatedTime", "")
            reply = (
                f"Estado de la orden {ord_num}: {st} ({prog}% completado)."
                + (f" Tiempo estimado: {eta}." if eta else "")
            )
            return FastPathResult(
                reply=reply,
                tool_results=[{"tool": "track_order", "success": True, "payload": data}],
                ui_actions=[],
                tool_used="track_order",
                tool_data=data,
                confidence=0.96,
            )

    # 6. Low Stock Report (Staff only)
    low_stock_triggers = ("stock bajo", "bajo stock", "alerta de stock", "por agotarse", "stock critico")
    if any(t in norm for t in low_stock_triggers):
        if not is_staff:
            return FastPathResult(
                reply="Ese reporte de inventario es solo para el equipo de barra y administración. Si buscas algún producto del menú, dime y te digo si hay disponible.",
                tool_results=[{"tool": "get_low_stock_products", "success": False, "error": "PERMISSION_DENIED"}],
                ui_actions=[],
                tool_used="get_low_stock_products",
                tool_data={"status": "PERMISSION_DENIED"},
                confidence=0.97,
            )
        products = await catalog_fetcher()
        low_items = [
            {
                "id": p.get("id"),
                "name": p.get("name"),
                "sku": p.get("sku"),
                "stock": int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0)),
                "price": float(p.get("price") or 0.0),
            }
            for p in products
            if int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0)) <= 10
        ]
        if low_items:
            lines = [f"Reporte de stock bajo ({len(low_items)} productos con <= 10 unidades):"]
            for it in low_items:
                lines.append(f"- {it['name']} (SKU {it['sku']}): {it['stock']} unidades disponibles")
            reply = "\n".join(lines)
        else:
            reply = "Inventario saludable: actualmente no hay productos activos con stock menor o igual a 10 unidades."

        payload = {"status": "SUCCESS", "low_stock_count": len(low_items), "products": low_items}
        return FastPathResult(
            reply=reply,
            tool_results=[{"tool": "get_low_stock_products", "success": True, "payload": payload}],
            ui_actions=[],
            tool_used="get_low_stock_products",
            tool_data=payload,
            confidence=0.96,
        )

    # 7. Exact SKU stock check
    sku_match = _SKU_REGEX.search(clean)
    if sku_match and any(w in norm for w in ("stock", "disponible", "existencias", "quedan", "queda")):
        sku_val = sku_match.group(1).upper()
        call_res = await mcp_client.call_tool("consultar_stock", {"sku": sku_val}, trace_id=trace_id)
        if not call_res.get("is_error") and isinstance(call_res.get("structured_content"), dict):
            data = call_res["structured_content"]
            stock_qty = data.get("currentStock", 0)
            name = data.get("name", sku_val)
            status_lbl = data.get("status", "OPTIMO")
            reply = f"Stock de {name} ({sku_val}): {stock_qty} unidades disponibles (estado: {status_lbl})."
            return FastPathResult(
                reply=reply,
                tool_results=[{"tool": "check_stock", "success": True, "payload": data}],
                ui_actions=[],
                tool_used="check_stock",
                tool_data=data,
                confidence=0.95,
            )

    # 8. Barista extraction recipe
    method_match = _METHOD_REGEX.search(norm)
    if method_match and any(w in norm for w in ("receta", "prepara", "preparar", "calcula", "extraccion")):
        method_raw = method_match.group(1).upper().replace(" ", "_")
        grams_m = _GRAMS_REGEX.search(norm)
        grams = float(grams_m.group(1).replace(",", ".")) if grams_m else 18.0
        roast = "LIGHT" if ("claro" in norm or "light" in norm) else ("DARK" if ("oscuro" in norm or "dark" in norm) else "MEDIUM")
        cache_args = {"metodo": method_raw, "gramosCafe": grams, "nivelTueste": roast}
        recipe_data = await tool_cache.aget_tool_result("calcular_receta_extraccion", role_scope="PUBLIC", args=cache_args)
        if recipe_data is None:
            call_res = await mcp_client.call_tool("calcular_receta_extraccion", cache_args, trace_id=trace_id)
            if not call_res.get("is_error") and isinstance(call_res.get("structured_content"), dict):
                recipe_data = call_res["structured_content"]
                await tool_cache.aset_tool_result(
                    "calcular_receta_extraccion", recipe_data, ttl_seconds=300, role_scope="PUBLIC", args=cache_args
                )
        if isinstance(recipe_data, dict):
            water = recipe_data.get("waterVolumeMl", grams * 15.0)
            temp = recipe_data.get("waterTemperatureCelsius", 92)
            ratio = recipe_data.get("brewRatio", "1:15")
            grind = recipe_data.get("grindProfile", "Media")
            steps = recipe_data.get("steps") or []
            steps_txt = "\n".join(f"  {s}" for s in steps[:4])
            reply = (
                f"Receta Barista {recipe_data.get('method', method_raw)} ({grams:.0f}g de café, tueste {roast}):\n"
                f"- Agua: {float(water):.1f} ml a {temp}°C (ratio {ratio})\n"
                f"- Molienda: {grind}\n"
                + (f"Pasos:\n{steps_txt}" if steps_txt else "")
            )
            return FastPathResult(
                reply=reply.strip(),
                tool_results=[{"tool": "get_barista_recipe", "success": True, "payload": recipe_data}],
                ui_actions=[],
                tool_used="get_barista_recipe",
                tool_data=recipe_data,
                confidence=0.95,
            )

    # 9. Explicit Catalog Search ("busca <termino>" / "muestrame <termino>")
    search_m = re.match(r"^(?:busca|buscar|muestrame|muéstrame|filtrar)\s+(.+)$", norm)
    if search_m and not any(w in norm for w in ("pedidos", "ordenes", "clientes", "metricas")) and not has_history:
        q_term = search_m.group(1).strip()
        if 2 <= len(q_term) <= 40:
            products = await catalog_fetcher()
            matches = [
                p for p in products
                if q_term in strip_accents(str(p.get("name") or "").lower())
                or q_term in strip_accents(str(p.get("category") or "").lower())
                or q_term in strip_accents(str(p.get("description") or "").lower())
            ]
            if matches:
                lines = [f"Encontré {len(matches)} producto(s) relacionados con '{q_term}':"]
                for m in matches[:6]:
                    lines.append(f"- {m.get('name')} (${float(m.get('price') or 0):.2f} USD)")
                reply = "\n".join(lines)
            else:
                reply = f"No encontré productos activos que coincidan con '{q_term}' en el catálogo."
            ui_act = {
                "type": "TYPE_AND_SEARCH",
                "targetId": "catalog-search-input",
                "text": q_term,
                "delayMs": 0,
            }
            return FastPathResult(
                reply=reply,
                tool_results=[{"tool": "search_catalog", "success": True, "payload": {"query": q_term, "matches": matches}}],
                ui_actions=[ui_act],
                tool_used="search_catalog",
                tool_data={"query": q_term, "matches_count": len(matches)},
                confidence=0.92,
            )

    # 10. Simple Product Count / Catalog Listing
    count_triggers = (
        "cuantos productos",
        "productos tienen registrados",
        "que productos hay en el catalogo",
        "productos en catalogo",
    )
    if any(t in norm for t in count_triggers):
        products = await catalog_fetcher()
        if products:
            sample = ", ".join(
                f"{p.get('name')} (${float(p.get('price') or 0):.2f})"
                for p in products[:5]
            )
            reply = f"Actualmente contamos con {len(products)} productos activos en el catálogo. Algunos disponibles son: {sample}."
        else:
            reply = "Actualmente no hay productos activos registrados en el catálogo."
        return FastPathResult(
            reply=reply,
            tool_results=[{"tool": "list_products", "success": True, "payload": {"count": len(products)}}],
            ui_actions=[],
            tool_used="list_products",
            tool_data={"count": len(products)},
            confidence=0.93,
        )

    # 11. Admin Sales Summary / Dashboard Metrics (direct DB 3 cache + <150ms live fetch)
    sales_triggers = ("resumen de ventas", "metricas de ventas", "reporte de ventas", "ingresos totales")
    if any(t in norm for t in sales_triggers) and "pedido" not in norm:
        if not is_admin:
            return FastPathResult(
                reply="El resumen ejecutivo de ventas y métricas financieras está restringido al rol Administrador.",
                tool_results=[{"tool": "get_sales_metrics", "success": False, "error": "PERMISSION_DENIED"}],
                ui_actions=[],
                tool_used="get_sales_metrics",
                tool_data={"status": "PERMISSION_DENIED"},
                confidence=0.97,
            )
        metrics_data = await tool_cache.aget_tool_result("get_sales_metrics", role_scope="ADMIN", args={})
        if not isinstance(metrics_data, dict):
            metrics_data = await backend_client.get_dashboard_metrics(trace_id=trace_id)
            if isinstance(metrics_data, dict) and metrics_data:
                await tool_cache.aset_tool_result("get_sales_metrics", metrics_data, ttl_seconds=30, role_scope="ADMIN", args={})
        if isinstance(metrics_data, dict) and metrics_data:
            rev = float(metrics_data.get("totalRevenue") or 0.0)
            rev_week = float(metrics_data.get("totalRevenueWeek") or 0.0)
            orders = int(metrics_data.get("totalOrders") or 0)
            active_orders = int(metrics_data.get("activeOrders") or 0)
            top_prods = metrics_data.get("topSellingProducts") or []
            lines = [
                "Resumen ejecutivo de ventas actual en Sistema Café:",
                f"- Ingresos totales: ${rev:.2f} USD",
                f"- Ingresos de la semana: ${rev_week:.2f} USD",
                f"- Total de pedidos: {orders} ({active_orders} activos)",
            ]
            if isinstance(top_prods, list) and top_prods:
                top_summary = ", ".join(
                    f"{tp.get('productName') or tp.get('name')} ({int(tp.get('quantitySold') or tp.get('unitsSold') or 0)} uds.)"
                    for tp in top_prods[:3]
                )
                lines.append(f"- Productos más vendidos: {top_summary}")
            reply = "\n".join(lines)
            return FastPathResult(
                reply=reply,
                tool_results=[{"tool": "get_sales_metrics", "success": True, "payload": metrics_data}],
                ui_actions=[],
                tool_used="get_sales_metrics",
                tool_data=metrics_data,
                confidence=0.96,
            )

    # 12. Admin Registered Customers Count
    customer_count_triggers = ("clientes registrados", "cuantos clientes", "lista de clientes")
    if any(t in norm for t in customer_count_triggers):
        if not is_admin:
            return FastPathResult(
                reply="La consulta del padrón de clientes registrados está restringida al rol Administrador.",
                tool_results=[{"tool": "list_customers", "success": False, "error": "PERMISSION_DENIED"}],
                ui_actions=[],
                tool_used="list_customers",
                tool_data={"status": "PERMISSION_DENIED"},
                confidence=0.97,
            )
        cust_payload = await tool_cache.aget_tool_result("list_customers", role_scope="ADMIN", args={})
        if not isinstance(cust_payload, dict):
            customers = await backend_client.get_all_customers(trace_id=trace_id)
            if isinstance(customers, list):
                cust_payload = {"status": "SUCCESS", "total_customers": len(customers), "customers": customers[:10]}
                await tool_cache.aset_tool_result("list_customers", cust_payload, ttl_seconds=30, role_scope="ADMIN", args={})
        if isinstance(cust_payload, dict):
            total_c = int(cust_payload.get("total_customers") or 0)
            c_list = cust_payload.get("customers") or []
            sample_names = ", ".join(
                f"{(c.get('firstName') or '').strip()} {(c.get('lastName') or '').strip()}".strip()
                for c in c_list[:4]
                if (c.get('firstName') or c.get('lastName'))
            )
            reply = f"Actualmente hay {total_c} clientes registrados en Sistema Café." + (
                f" Algunos son: {sample_names}." if sample_names else ""
            )
            return FastPathResult(
                reply=reply,
                tool_results=[{"tool": "list_customers", "success": True, "payload": cust_payload}],
                ui_actions=[],
                tool_used="list_customers",
                tool_data=cust_payload,
                confidence=0.95,
            )

    # 13. Direct UI route commands
    if norm in ("ir a la tienda", "llevame a la tienda", "ver menu", "ver el menu", "ir al menu"):
        return FastPathResult(
            reply="Te llevo al menú de la cafetería para que explores nuestros productos.",
            tool_results=[{"tool": "navigate_ui", "success": True, "payload": {"route": "/store"}}],
            ui_actions=[{"type": "NAVIGATE", "route": "/store", "delayMs": 0}],
            tool_used="navigate_ui",
            tool_data={"route": "/store"},
            confidence=0.95,
        )
    if norm in ("ir al dashboard", "llevame al dashboard", "abrir dashboard"):
        if is_admin:
            return FastPathResult(
                reply="Te dirijo al Dashboard de Operaciones y Métricas.",
                tool_results=[{"tool": "navigate_ui", "success": True, "payload": {"route": "/dashboard"}}],
                ui_actions=[{"type": "NAVIGATE", "route": "/dashboard", "delayMs": 0}],
                tool_used="navigate_ui",
                tool_data={"route": "/dashboard"},
                confidence=0.95,
            )
        return FastPathResult(
            reply="El acceso al Dashboard ejecutivo es exclusivo para el rol Administrador.",
            tool_results=[{"tool": "navigate_ui", "success": False, "error": "PERMISSION_DENIED"}],
            ui_actions=[],
            tool_used="navigate_ui",
            tool_data={"status": "PERMISSION_DENIED"},
            confidence=0.97,
        )

    return None
