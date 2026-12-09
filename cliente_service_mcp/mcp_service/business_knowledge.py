"""
Base de conocimiento público y estructura organizacional filtrada por rol para Sistema Café.
Provee datos institucionales verificados (sucursales, pagos, políticas, lealtad) y aplica control
de acceso RBAC estricto junto con `fast_path`, `gemini_service` y `tool_cache` (Redis DB 3).
"""

from typing import Any, Dict, List, Optional

# Catálogo estático de información institucional pública para evitar alucinaciones del LLM
PUBLIC_BUSINESS_INFO: Dict[str, Any] = {
    "empresa": {
        "nombre": "Sistema Café",
        "eslogan": "Café de especialidad, repostería artesanal y operación digital trazable",
        "historia": (
            "Fundada en 2021 como laboratorio de tostión y barra de especialidad, Sistema Café "
            "integra gestión digital de comandas, catálogo en tiempo real y programa de fidelización "
            "para clientes registrados."
        ),
    },
    "sucursales_y_horarios": [
        {
            "sucursal": "Matriz Centro Histórico",
            "direccion": "Av. República de El Salvador y Moscú, Local 12",
            "horario_semana": "Lunes a Viernes: 07:00 - 20:30",
            "horario_fin_de_semana": "Sábado y Domingo: 08:00 - 19:00",
        },
        {
            "sucursal": "Barra Campus Norte",
            "direccion": "Av. 10 de Agosto y Colón, Planta Baja",
            "horario_semana": "Lunes a Viernes: 07:30 - 19:30",
            "horario_fin_de_semana": "Sábado y Domingo: 09:00 - 17:00",
        },
    ],
    "metodos_de_pago": [
        "Tarjeta de crédito y débito (Visa, Mastercard)",
        "Transferencia bancaria directa con comprobante",
        "Pago en efectivo en caja contra entrega en barra",
    ],
    "politicas": {
        "compras_y_cuenta": (
            "El catálogo es público para explorar y armar carrito, pero la facturación y envío de "
            "pedidos requiere una cuenta de cliente autenticada para evitar pedidos falsos."
        ),
        "devoluciones_y_garantia": (
            "Si una bebida o producto de repostería presenta defecto de preparación o temperatura, "
            "se reemplaza en barra sin costo adicional dentro de los primeros 15 minutos tras la entrega."
        ),
        "cancelaciones": (
            "Los pedidos pueden cancelarse únicamente mientras su estado siga en PENDING "
            "antes de iniciar la preparación en barra."
        ),
        "facturacion": "Todos los precios están expresados en USD y el checkout desglosa el IVA (12%).",
    },
    "programa_lealtad": [
        {"nivel": "BRONCE", "rango_puntos": "0 - 199 pts", "beneficio": "10 puntos por cada $10 USD"},
        {"nivel": "PLATA", "rango_puntos": "200 - 499 pts", "beneficio": "5% de descuento en bebidas"},
        {"nivel": "ORO", "rango_puntos": "500 - 999 pts", "beneficio": "10% de descuento y prioridad en barra"},
        {"nivel": "PLATINO", "rango_puntos": "1000+ pts", "beneficio": "15% de descuento y atención preferencial"},
    ],
    "contacto": {
        "canal_web": "Asistente de Soporte en plataforma (/chat)",
        "correo": "atencion@sistemacafe.local",
        "telefono": "+593 2 600 4120",
        "atencion": "Respuesta inmediata en barra durante horarios operativos",
    },
}


def get_public_business_info(topic: Optional[str] = None) -> Dict[str, Any]:
    """
    Resuelve información pública verificada de Sistema Café según un tópico opcional.
    Parámetros: `topic` (ej. 'horarios', 'pagos', 'politicas', 'lealtad', 'contacto', 'historia').
    Retorna un diccionario `{"tema": str, "contenido": Any}` seguro para caché pública en Redis DB 3.
    """
    clean_topic = (topic or "general").strip().lower()

    # Mapeo por palabras clave para responder de forma focalizada sin saturar tokens del prompt
    if any(k in clean_topic for k in ("hist", "empres", "quien", "somos")):
        resolved_topic = "historia"
        content: Any = PUBLIC_BUSINESS_INFO["empresa"]
    elif any(k in clean_topic for k in ("sucur", "horar", "ubic", "direc", "donde", "abren")):
        resolved_topic = "horarios"
        content = PUBLIC_BUSINESS_INFO["sucursales_y_horarios"]
    elif any(k in clean_topic for k in ("pago", "tarjet", "efect", "transfer")):
        resolved_topic = "pagos"
        content = PUBLIC_BUSINESS_INFO["metodos_de_pago"]
    elif any(k in clean_topic for k in ("polit", "devol", "garant", "cancel", "factur", "iva")):
        resolved_topic = "politicas"
        content = PUBLIC_BUSINESS_INFO["politicas"]
    elif any(k in clean_topic for k in ("leal", "fidel", "punto", "nivel", "membres")):
        resolved_topic = "lealtad"
        content = PUBLIC_BUSINESS_INFO["programa_lealtad"]
    elif any(k in clean_topic for k in ("contact", "tel", "correo", "soporte")):
        resolved_topic = "contacto"
        content = PUBLIC_BUSINESS_INFO["contacto"]
    else:
        resolved_topic = "general"
        content = PUBLIC_BUSINESS_INFO

    return {
        "tema": resolved_topic,
        "contenido": content,
    }


def build_organizational_structure(
    user_role: Optional[str],
    baristas_list: Optional[List[Dict[str, Any]]] = None,
    area_filter: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Construye la vista organizacional aplicando principio de mínimo privilegio (RBAC/PBAC) estricto:
    - `user_role`: rol verificado desde el JWT (`ROLE_ADMIN`, `ROLE_BARISTA` o `ROLE_CUSTOMER`).
    - `baristas_list`: cuentas reales de baristas consultadas al backend (solo proyectadas a ADMIN).
    - `area_filter`: filtro textual opcional por área o responsable.
    Retorna la vista particionada por rol para evitar exposición de organigrama o cuentas internas a clientes.
    """
    norm_role = (user_role or "CUSTOMER").strip().upper()
    area_q = (area_filter or "").strip().lower()

    if "ADMIN" in norm_role:
        # Proyecta únicamente campos no sensibles de baristas (nunca hashes, correos privados ni tokens)
        sanitized_baristas = [
            {
                "username": b.get("username", ""),
                "enabled": bool(b.get("enabled", True)),
                "roles": b.get("roles") or ["ROLE_BARISTA"],
            }
            for b in (baristas_list or [])
            if isinstance(b, dict)
        ]

        org_areas = [
            {
                "area": "Gerencia General y Dirección Comercial",
                "responsable": "Dirección Administrativa Sistema Café",
                "alcance": "Estrategia comercial, control financiero, catálogo y gestión de personal.",
            },
            {
                "area": "Coordinación de TI y Seguridad",
                "responsable": "Bryam Romero (Coordinador de TI)",
                "alcance": "Arquitectura empresarial, seguridad PBAC, trazabilidad y auditoría inmutable.",
            },
            {
                "area": "Desarrollo de Software e Integración IA/MCP",
                "responsable": "Juan Huertas (Practicante / Desarrollo Full-Stack)",
                "alcance": "Backend Spring Boot, frontend React, servidores MCP y pruebas de calidad.",
            },
            {
                "area": "Operaciones de Barra y Atención en Turnos",
                "responsable": "Equipo de Baristas Operativos",
                "alcance": "Preparación de bebidas, control de extracción, despacho de órdenes e inventario diario.",
            },
        ]
        if area_q:
            filtered = [a for a in org_areas if area_q in a["area"].lower() or area_q in a["responsable"].lower()]
            if filtered:
                org_areas = filtered

        return {
            "nivel_acceso": "ADMIN",
            "organigrama": org_areas,
            "baristas_activos": sanitized_baristas,
            "total_baristas": len(sanitized_baristas),
        }

    if "BARISTA" in norm_role:
        # Vista operativa restringida: excluye datos administrativos, gerenciales y listado de cuentas
        ops_areas = [
            {
                "area": "Supervisión de Barra y Turnos",
                "canal": "Coordinación de Turno en Barra (/orders)",
                "funciones": "Distribución de comandas, control de tiempos y reporte de quiebres de stock.",
            },
            {
                "area": "Estación de Espresso, Filtrados y Repostería",
                "canal": "Equipo de Baristas en Turno",
                "funciones": "Preparación de bebidas, calibración de molinos y entrega en barra READY.",
            },
            {
                "area": "Bodega e Inventario Diario",
                "canal": "Módulo de Disponibilidad (/catalog)",
                "funciones": "Verificación de stock mínimo y reposición operativa de insumos.",
            },
            {
                "area": "Soporte Técnico Interno TI",
                "canal": "Mesa de Ayuda de Coordinación de TI",
                "funciones": "Soporte de incidencias en POS, red o terminal de comandas.",
            },
        ]
        if area_q:
            filtered = [a for a in ops_areas if area_q in a["area"].lower() or area_q in a["funciones"].lower()]
            if filtered:
                ops_areas = filtered

        return {
            "nivel_acceso": "BARISTA",
            "estructura_operativa": ops_areas,
            "nota_privacidad": "Vista operativa de barra: la gestión administrativa y cuentas de usuarios es exclusiva de Administración.",
        }

    # Perfil cliente/visitante: únicamente canales públicos de atención sin exponer estructura interna
    return {
        "nivel_acceso": "CUSTOMER",
        "canales_atencion": [
            {
                "area": "Atención al Cliente y Baristas en Barra",
                "disponibilidad": "Lunes a Viernes 07:00 - 20:30 | Fines de semana según sucursal",
                "descripcion": "Equipo de baristas disponible en nuestras sucursales para orientarte en tu pedido.",
            },
            {
                "area": "Soporte Digital Sistema Café",
                "disponibilidad": "Asistente /chat o atencion@sistemacafe.local",
                "descripcion": "Atención sobre menú, carrito, seguimiento de tus pedidos y programa de lealtad.",
            },
        ],
        "nota_privacidad": "Por políticas de seguridad, la estructura interna y cuentas del personal no son visibles para clientes.",
    }
