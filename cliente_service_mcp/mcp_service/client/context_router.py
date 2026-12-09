"""
Enrutador dinámico de contexto, poda de herramientas (RBAC + enrutamiento por dominio),
compresión tabular de catálogo/carrito y constructor de prefijo determinista para Context Caching en Gemini.
"""

from dataclasses import dataclass
import re
from typing import Any, Dict, List, Optional, Tuple
from mcp_service.memory.semantic_cache import strip_accents

# Canonical tool definitions (kept in single source of truth and pruned dynamically per turn)
ALL_TOOL_DECLARATIONS: List[Dict[str, Any]] = [
    {
        "name": "add_to_cart",
        "description": "Añade un producto del menú al carrito de compras del cliente usando su product_id del catálogo.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "product_id": {
                    "type": "INTEGER",
                    "description": "ID numérico del producto en el catálogo (ej: 1, 2, 3).",
                },
                "quantity": {
                    "type": "INTEGER",
                    "description": "Cantidad de unidades a agregar (por defecto 1).",
                },
            },
            "required": ["product_id"],
        },
    },
    {
        "name": "search_catalog",
        "description": "Busca productos de cafetería por nombre, categoría o descripción.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "query": {
                    "type": "STRING",
                    "description": "Término de búsqueda deseado (ej: 'cappuccino', 'croissant', 'galleta').",
                }
            },
            "required": ["query"],
        },
    },
    {
        "name": "check_stock",
        "description": "Consulta las existencias y nivel de stock de un producto por SKU o ID.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "sku": {
                    "type": "STRING",
                    "description": "Código SKU del producto (ej: 'COF-GEISHA-8828').",
                }
            },
            "required": ["sku"],
        },
    },
    {
        "name": "create_coffee_product",
        "description": "Registra un nuevo producto en el catálogo comercial de la cafetería (solo Administrador).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "name": {"type": "STRING", "description": "Nombre comercial del producto."},
                "category": {
                    "type": "STRING",
                    "description": "Categoría: BEBIDAS_CALIENTES, BEBIDAS_FRIAS, REPOSTERIA, DESAYUNOS, SNACKS, OTROS.",
                },
                "price": {"type": "NUMBER", "description": "Precio unitario en USD (ej: 3.50, 4.00)."},
                "stock": {"type": "INTEGER", "description": "Cantidad de unidades disponibles en inventario."},
                "description": {"type": "STRING", "description": "Descripción breve del producto."},
                "imageUrl": {"type": "STRING", "description": "URL opcional de imagen representativa."},
            },
            "required": ["name", "price"],
        },
    },
    {
        "name": "request_catalog_reset",
        "description": "Inicia la solicitud para vaciar o eliminar todos los cafés del catálogo. Requiere confirmación 2FA del Administrador.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "reason": {"type": "STRING", "description": "Motivo expresado por el administrador para el reseteo."}
            },
        },
    },
    {
        "name": "confirm_catalog_reset",
        "description": "Confirma y ejecuta el borrado o reseteo total de los cafés del catálogo si el Administrador reitera su decisión (Paso 2 de 2FA).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "confirmation_phrase": {
                    "type": "STRING",
                    "description": "Frase de confirmación enviada por el usuario.",
                }
            },
        },
    },
    {
        "name": "track_order",
        "description": "Rastrea el estado en tiempo real de una orden de compra mediante su código (ej: ORD-2026-0001).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "order_number": {"type": "STRING", "description": "Número o código de orden (ej: 'ORD-2026-0001')."}
            },
            "required": ["order_number"],
        },
    },
    {
        "name": "get_barista_recipe",
        "description": "Calcula recetas técnicas de extracción para métodos como V60, Chemex, Aeropress o Espresso.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "method": {"type": "STRING", "description": "Método de extracción: V60, CHEMEX, AEROPRESS, ESPRESSO."},
                "grams": {"type": "NUMBER", "description": "Gramos de café a utilizar (ej: 18.0)."},
            },
            "required": ["method"],
        },
    },
    {
        "name": "navigate_ui",
        "description": "Navega y desplaza visualmente al usuario a una sección o pantalla de la aplicación web.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "route": {
                    "type": "STRING",
                    "description": "Ruta destino: '/carritocliente', '/my-orders', '/store', '/orders', '/catalog', '/dashboard', '/customers', '/chat'.",
                },
                "target_id": {"type": "STRING", "description": "Identificador DOM opcional para enfocar con spotlight."},
                "highlight_message": {"type": "STRING", "description": "Mensaje opcional para etiqueta flotante."},
            },
            "required": ["route"],
        },
    },
    {
        "name": "get_my_orders",
        "description": "Obtiene el historial completo de pedidos de café del cliente o usuario autenticado.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "status": {
                    "type": "STRING",
                    "description": "Filtro opcional: PENDING, CONFIRMED, PREPARING, READY_FOR_PICKUP, DELIVERED, CANCELLED.",
                }
            },
        },
    },
    {
        "name": "update_coffee_product",
        "description": "Actualiza el precio, stock o datos de un producto en el catálogo por su nombre, ID o SKU (solo Administrador).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "product_name": {"type": "STRING", "description": "Nombre o término del producto a actualizar."},
                "price": {"type": "NUMBER", "description": "Nuevo precio unitario en USD."},
                "stock": {"type": "INTEGER", "description": "Nuevo stock en unidades disponibles."},
                "category": {"type": "STRING", "description": "Categoría del producto."},
                "description": {"type": "STRING", "description": "Nueva descripción del producto."},
            },
            "required": ["product_name"],
        },
    },
    {
        "name": "deactivate_coffee_product",
        "description": "Elimina o desactiva un café específico del catálogo comercial (solo Administrador).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "product_name": {"type": "STRING", "description": "Nombre o término del producto a desactivar."}
            },
            "required": ["product_name"],
        },
    },
    {
        "name": "list_orders",
        "description": "Supervisa y lista los pedidos y comandas de la cafetería para el Barista o Administrador.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "status": {
                    "type": "STRING",
                    "description": "Filtro opcional: PENDING, CONFIRMED, PREPARING, READY, DELIVERED, CANCELLED.",
                }
            },
        },
    },
    {
        "name": "update_order_status",
        "description": "Actualiza o avanza el estado de una comanda u orden en la barra (solo Barista o Administrador).",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "order_number": {"type": "STRING", "description": "Código de la orden (ej: 'ORD-594C7C55')."},
                "new_status": {"type": "STRING", "description": "Nuevo estado: PREPARING, READY, DELIVERED, CANCELLED."},
            },
            "required": ["order_number", "new_status"],
        },
    },
    {
        "name": "get_sales_metrics",
        "description": "Obtiene métricas ejecutivas del Dashboard en tiempo real (solo Administrador).",
        "parameters": {"type": "OBJECT", "properties": {}},
    },
    {
        "name": "list_customers",
        "description": "Lista los clientes registrados en la cafetería, su nivel de lealtad y puntos (solo Administrador).",
        "parameters": {"type": "OBJECT", "properties": {}},
    },
    {
        "name": "get_low_stock_products",
        "description": "Obtiene los productos activos en catálogo con stock bajo o crítico (<= 10 unidades).",
        "parameters": {"type": "OBJECT", "properties": {}},
    },
    {
        "name": "consultar_info_negocio",
        "description": "Retorna información pública verificada de Sistema Café: historia, sucursales, horarios, pagos, políticas, lealtad y contacto.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "topic": {
                    "type": "STRING",
                    "description": "Tema opcional: historia, sucursales, horarios, pagos, politicas, lealtad, contacto o general.",
                }
            },
        },
    },
    {
        "name": "consultar_estructura_organizacional",
        "description": "Consulta la estructura organizacional y miembros del equipo aplicando filtrado estricto por rol.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "area": {"type": "STRING", "description": "Filtro opcional por área o función (ej: barra, TI, gerencia)."}
            },
        },
    },
]

TOOL_BY_NAME: Dict[str, Dict[str, Any]] = {
    t["name"]: t for t in ALL_TOOL_DECLARATIONS
}

# Strict RBAC/PBAC allowed tool sets per role
ROLE_ALLOWED_TOOLS: Dict[str, frozenset[str]] = {
    "ROLE_CUSTOMER": frozenset({
        "add_to_cart",
        "check_stock",
        "consultar_estructura_organizacional",
        "consultar_info_negocio",
        "get_barista_recipe",
        "get_my_orders",
        "navigate_ui",
        "search_catalog",
        "track_order",
    }),
    "ROLE_BARISTA": frozenset({
        "check_stock",
        "consultar_estructura_organizacional",
        "consultar_info_negocio",
        "get_barista_recipe",
        "get_low_stock_products",
        "list_orders",
        "navigate_ui",
        "search_catalog",
        "track_order",
        "update_order_status",
    }),
    "ROLE_ADMIN": frozenset(TOOL_BY_NAME.keys()),
}

# Canonical domain bundles (3-6 tools per focused domain, sorted alphabetically for deterministic prefix)
DOMAIN_TOOL_BUNDLES: Dict[str, Tuple[str, ...]] = {
    "CATALOG_SHOPPING": ("add_to_cart", "navigate_ui", "search_catalog"),
    "CATALOG_ADMIN": (
        "create_coffee_product",
        "deactivate_coffee_product",
        "navigate_ui",
        "search_catalog",
        "update_coffee_product",
    ),
    "CATALOG_RESET": (
        "confirm_catalog_reset",
        "navigate_ui",
        "request_catalog_reset",
    ),
    "INVENTORY_STOCK": (
        "check_stock",
        "get_low_stock_products",
        "navigate_ui",
        "search_catalog",
    ),
    "ORDERS_CUSTOMER": ("get_my_orders", "navigate_ui", "track_order"),
    "ORDERS_STAFF": ("list_orders", "navigate_ui", "track_order", "update_order_status"),
    "ANALYTICS_CUSTOMERS": (
        "get_low_stock_products",
        "get_sales_metrics",
        "list_customers",
        "navigate_ui",
    ),
    "BARISTA_EXTRACTION": ("get_barista_recipe", "search_catalog"),
    "BUSINESS_ORG": (
        "consultar_estructura_organizacional",
        "consultar_info_negocio",
        "navigate_ui",
    ),
    "NAVIGATION_CART": ("add_to_cart", "navigate_ui", "search_catalog"),
}

# Domain lexical patterns (precompiled / fast substring checks after accent stripping)
_DOMAIN_RULES: List[Tuple[str, Tuple[str, ...]]] = [
    ("CATALOG_RESET", ("reseteo", "vaciar catalogo", "borra todos", "elimina todos", "opcion b", "proceder con el reseteo")),
    ("BUSINESS_ORG", (
        "horario", "sucursal", "ubicacion", "direccion", "donde quedan", "donde estan",
        "metodo de pago", "metodos de pago", "tarjeta", "efectivo", "transferencia",
        "politica", "devolucion", "garantia", "facturacion", "iva", "historia", "contacto",
        "telefono", "correo", "lealtad", "fidelidad", "membresia", "puntos",
        "organigrama", "estructura", "organizacional", "quien dirige", "coordinador", "gerencia",
        "equipo de trabajo", "personal", "baristas activos",
    )),
    ("ANALYTICS_CUSTOMERS", (
        "metrica", "dashboard", "ventas", "ingresos", "reporte", "estadistica",
        "clientes registrados", "directorio de clientes", "lista de clientes", "listado de clientes",
    )),
    ("ORDERS_STAFF", (
        "comanda", "comandas", "pedidos", "por hacer", "para hacer",
        "pedidos pendientes", "ordenes pendientes", "en preparacion",
        "marcar como", "pasa la orden", "actualizar orden", "actualizar estado", "cambiar estado",
        "despacho", "pos",
    )),
    ("ORDERS_CUSTOMER", (
        "mis pedidos", "mis compras", "mis ordenes", "historial de pedidos",
        "ord-", "tracking", "rastreo", "rastrear", "estado de mi orden", "estado de mi pedido",
    )),
    ("BARISTA_EXTRACTION", (
        "receta", "v60", "chemex", "aeropress", "extraccion", "molienda", "gramos",
        "prensa francesa", "ratio", "temperatura de agua",
    )),
    ("CATALOG_ADMIN", (
        "crea un", "crear un", "crea ", "registra un", "registrar un",
        "nuevo producto", "nueva bebida", "agrega un producto", "agrega una ", "agregar un producto",
        "actualiza el precio", "actualizar el precio", "actualiza el stock", "modifica el",
        "desactiva", "desactivar", "elimina", "eliminar", "borra", "borrar", "ya no vendemos", "quitar producto",
    )),
    ("INVENTORY_STOCK", (
        "stock", "existencias", "inventario", "bajo stock", "stock bajo",
        "agotarse", "alerta de stock", "sku", "prd-", "cof-", "caf-",
    )),
    ("NAVIGATION_CART", (
        "carrito", "carro", "canasta", "pagar", "checkout", "llevo gastado",
        "revisemos", "finalizar compra", "llevame", "ir a ", "ver mi ",
    )),
    ("CATALOG_SHOPPING", (
        "menu", "carta", "catalogo", "producto", "cafe", "bebida", "reposteria",
        "desayuno", "snack", "recomienda", "sugiere", "busca", "muestrame",
        "agrega", "anade", "comprar", "cappuccino", "americano", "latte",
        "espresso", "croissant", "galleta", "mocha", "chocolate", "precio", "cuesta",
    )),
]

_CATALOG_REQUIRED_DOMAINS = frozenset({
    "CATALOG_SHOPPING",
    "CATALOG_ADMIN",
    "INVENTORY_STOCK",
    "NAVIGATION_CART",
    "BARISTA_EXTRACTION",
    "AMBIGUOUS",
})


@dataclass(frozen=True)
class RoutingPlan:
    """Plan de ejecución resuelto por el enrutador: dominio principal, herramientas podadas y necesidad de catálogo."""
    domain: str
    role_norm: str
    tools: List[Dict[str, Any]]
    tools_sent_count: int
    needs_catalog: bool
    include_sku_in_catalog: bool


def normalize_role_key(user_role: Optional[str]) -> str:
    """Mapea el rol proveniente del JWT hacia una clave canónica (`ROLE_ADMIN`, `ROLE_BARISTA`, `ROLE_CUSTOMER`)."""
    up = (user_role or "ROLE_CUSTOMER").strip().upper()
    if "ADMIN" in up:
        return "ROLE_ADMIN"
    if "BARISTA" in up:
        return "ROLE_BARISTA"
    return "ROLE_CUSTOMER"


def route_context(
    user_message: str,
    user_role: Optional[str],
    has_pending_action: bool = False,
) -> RoutingPlan:
    """
    Enrutador ultrarrápido (< 1 ms) basado en RBAC + palabras clave de dominio.
    Reduce las herramientas enviadas a Gemini de 19+ a un subconjunto focalizado (3-8 tools),
    ordenado alfabéticamente para maximizar aciertos de Gemini Implicit Context Caching.
    """
    role_norm = normalize_role_key(user_role)
    allowed_set = ROLE_ALLOWED_TOOLS[role_norm]
    norm_msg = strip_accents((user_message or "").lower().strip())

    matched_domains: List[str] = []
    for domain_name, keywords in _DOMAIN_RULES:
        if any(kw in norm_msg for kw in keywords):
            matched_domains.append(domain_name)

    if has_pending_action and role_norm == "ROLE_ADMIN":
        if "CATALOG_RESET" not in matched_domains:
            matched_domains.insert(0, "CATALOG_RESET")

    # Adjust role-specific order domain
    resolved_domains: List[str] = []
    for d in matched_domains:
        if d == "ORDERS_CUSTOMER" and role_norm in ("ROLE_ADMIN", "ROLE_BARISTA") and "ord-" not in norm_msg and "mis " not in norm_msg:
            resolved_domains.append("ORDERS_STAFF")
        elif d == "ORDERS_STAFF" and role_norm == "ROLE_CUSTOMER":
            resolved_domains.append("ORDERS_CUSTOMER")
        elif d == "CATALOG_ADMIN" and role_norm != "ROLE_ADMIN":
            resolved_domains.append("CATALOG_SHOPPING")
        elif d == "CATALOG_RESET" and role_norm != "ROLE_ADMIN":
            resolved_domains.append("CATALOG_SHOPPING")
        elif d == "ANALYTICS_CUSTOMERS" and role_norm == "ROLE_CUSTOMER":
            resolved_domains.append("BUSINESS_ORG")
        else:
            if d not in resolved_domains:
                resolved_domains.append(d)

    selected_names: set[str] = set()
    if not resolved_domains:
        primary_domain = "AMBIGUOUS"
        # Safe minimal multi-domain fallback per role (<= 7 tools)
        if role_norm == "ROLE_ADMIN":
            selected_names.update((
                "consultar_estructura_organizacional",
                "consultar_info_negocio",
                "get_low_stock_products",
                "get_sales_metrics",
                "list_orders",
                "navigate_ui",
                "search_catalog",
            ))
        elif role_norm == "ROLE_BARISTA":
            selected_names.update((
                "check_stock",
                "consultar_info_negocio",
                "get_barista_recipe",
                "get_low_stock_products",
                "list_orders",
                "navigate_ui",
                "search_catalog",
            ))
        else:
            selected_names.update((
                "add_to_cart",
                "consultar_info_negocio",
                "get_my_orders",
                "navigate_ui",
                "search_catalog",
                "track_order",
            ))
    elif len(resolved_domains) == 1:
        primary_domain = resolved_domains[0]
        selected_names.update(DOMAIN_TOOL_BUNDLES.get(primary_domain, ("navigate_ui", "search_catalog")))
    else:
        primary_domain = resolved_domains[0]
        # Union of up to top 2 domains capped at 8 tools
        for dom in resolved_domains[:2]:
            for tname in DOMAIN_TOOL_BUNDLES.get(dom, ()):
                if len(selected_names) < 8:
                    selected_names.add(tname)

    # Enforce strict RBAC whitelist + alphabetical deterministic ordering
    filtered_sorted_names = sorted(name for name in selected_names if name in allowed_set)
    # Guarantee navigate_ui is present if allowed and list is tiny
    if not filtered_sorted_names and "navigate_ui" in allowed_set:
        filtered_sorted_names = ["navigate_ui"]

    tools = [TOOL_BY_NAME[name] for name in filtered_sorted_names if name in TOOL_BY_NAME]

    needs_catalog = any(d in _CATALOG_REQUIRED_DOMAINS for d in (resolved_domains or [primary_domain]))
    include_sku = (role_norm in ("ROLE_ADMIN", "ROLE_BARISTA")) or ("sku" in norm_msg) or any(
        pfx in norm_msg for pfx in ("prd-", "cof-", "caf-")
    )

    return RoutingPlan(
        domain=primary_domain,
        role_norm=role_norm,
        tools=tools,
        tools_sent_count=len(tools),
        needs_catalog=needs_catalog,
        include_sku_in_catalog=include_sku,
    )


def format_compact_catalog(products: List[Dict[str, Any]], include_sku: bool = False) -> str:
    """
    Comprime el catálogo vivo en formato tabular denso para minimizar tokens de entrada:
    `ID|Nombre|Cat|PrecioUSD|Stock|Notas` (agregando `SKU` solo para personal o consultas explícitas de SKU).
    """
    if not products:
        return "CATÁLOGO (vacío): No hay productos registrados."

    header = (
        "CATÁLOGO REAL EN TIEMPO REAL (ID|Nombre|Cat|PrecioUSD|Stock|SKU|Notas):"
        if include_sku
        else "CATÁLOGO REAL EN TIEMPO REAL (ID|Nombre|Cat|PrecioUSD|Stock|Notas):"
    )
    rows = [header]
    for p in products:
        pid = p.get("id", "")
        name = str(p.get("name") or p.get("nombre") or "").replace("|", "/").strip()
        cat = str(p.get("category") or "BEBIDAS_CALIENTES").strip()
        price = float(p.get("price") or p.get("precio") or p.get("unitPrice") or 0.0)
        stock = int(p.get("stockQuantity") if p.get("stockQuantity") is not None else (p.get("stock") or 0))
        notes = str(p.get("description") or "").replace("|", "/").replace("\n", " ").strip()[:65]
        if include_sku:
            sku = str(p.get("sku") or "").strip()
            rows.append(f"{pid}|{name}|{cat}|{price:.2f}|{stock}|{sku}|{notes}")
        else:
            rows.append(f"{pid}|{name}|{cat}|{price:.2f}|{stock}|{notes}")
    return "\n".join(rows)


def format_compact_cart(current_cart: Optional[List[Dict[str, Any]]]) -> str:
    """Serializa el carrito actual del cliente en resumen compacto de líneas y subtotal USD."""
    if not current_cart:
        return "Vacío (0 productos)."
    lines = []
    total = 0.0
    for c_item in current_cart:
        c_name = c_item.get("name") or c_item.get("nombre") or "Café"
        c_qty = int(c_item.get("quantity") or c_item.get("cantidad") or 1)
        c_price = float(c_item.get("price") or c_item.get("precio") or c_item.get("unitPrice") or 0.0)
        c_sub = c_qty * c_price
        total += c_sub
        lines.append(f"- {c_qty}x {c_name} (${c_price:.2f} c/u = ${c_sub:.2f})")
    lines.append(f"Total carrito: ${total:.2f} USD")
    return "\n".join(lines)


def build_gemini_prompt_parts(
    *,
    immutable_system_prompt: str,
    plan: RoutingPlan,
    user_prompt: str,
    conversation_history: Optional[List[Dict[str, str]]],
    cart_context: str,
    compact_catalog_text: Optional[str],
    max_turns: int = 6,
    voice_mode: bool = False,
) -> Tuple[str, List[Dict[str, Any]], List[Dict[str, Any]]]:
    """
    Construye las partes del payload de Gemini optimizadas para Context Caching implícito:
    - Prefijo estático: `immutable_system_prompt` + herramientas del dominio ordenadas (cero datos volátiles).
    - Sufijo dinámico: ventana de historial reciente + carrito en tiempo real + catálogo compacto + consulta.
    Retorna `(system_instruction_text, tools_payload, contents_list)`.
    """
    contents: List[Dict[str, Any]] = []
    max_msgs = max(2, max_turns * 2)
    if conversation_history:
        for turn in conversation_history[-max_msgs:]:
            role_val = turn.get("role", "user")
            gemini_role = "user" if role_val in ("user", "human") else "model"
            content_text = (turn.get("content") or "").strip()
            if content_text:
                # Truncate overly verbose older messages to keep prompt lean
                if len(content_text) > 420:
                    content_text = content_text[:417] + "..."
                contents.append({"role": gemini_role, "parts": [{"text": content_text}]})

    dynamic_sections = [
        "[CONTEXTO DINÁMICO EN TIEMPO REAL]",
        f"ESTADO ACTUAL DEL CARRITO DE COMPRAS DEL CLIENTE (React):\n{cart_context}",
    ]
    if compact_catalog_text:
        dynamic_sections.append(compact_catalog_text)
    if voice_mode:
        dynamic_sections.append(
            "[MODO VOZ CONVERSACIONAL ACTIVO]: Habla como un barista y anfitrión real de cafetería: "
            "cálido, cercano, empático y totalmente natural, nunca como un bot o un manual técnico. "
            "Usa expresiones cotidianas suaves cuando encajen ('¡Claro!', 'Con mucho gusto,', 'Te cuento,', 'Mira,'), "
            "conecta tus ideas en 2 a 4 oraciones fluidas usando comas y conectores en lugar de frases cortas y secas. "
            "Evita repetir frases robóticas como 'Como asistente de Sistema Café' o 'Se ha procesado'. "
            "Di los precios de forma natural (ej. 'tres dólares con cincuenta' o '3 dólares con 50'), "
            "omite códigos técnicos o SKU salvo que te los pidan, y prohíbe tablas Markdown, asteriscos, viñetas o enlaces."
        )
    dynamic_sections.append(f"Consulta del usuario: {user_prompt}")

    trailing_user_text = "\n\n".join(dynamic_sections)
    contents.append({"role": "user", "parts": [{"text": trailing_user_text}]})

    tools_payload = [{"function_declarations": plan.tools}] if plan.tools else []
    return immutable_system_prompt, tools_payload, contents
