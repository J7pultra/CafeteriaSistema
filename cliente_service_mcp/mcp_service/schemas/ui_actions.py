"""
Esquemas Pydantic de contrato para co-navegación UI en tiempo real, clasificación de intenciones
y payloads de chat entre el agente Python, `structured_extractor.py` y el frontend React.
Estandariza tipos fuertes y valores por defecto seguros para evitar errores de deserialización.
"""

from enum import Enum
from typing import Any, Dict, List, Optional
from pydantic import BaseModel, Field


class UIActionType(str, Enum):
    """Catálogo cerrado de comandos visuales que el frontend React sabe interpretar y ejecutar."""

    NAVIGATE = "NAVIGATE"
    TYPE_AND_SEARCH = "TYPE_AND_SEARCH"
    HIGHLIGHT_ELEMENT = "HIGHLIGHT_ELEMENT"
    ADD_TO_CART_VISUAL = "ADD_TO_CART_VISUAL"
    OPEN_CART_DRAWER = "OPEN_CART_DRAWER"
    CLOSE_CART_DRAWER = "CLOSE_CART_DRAWER"


class UIAction(BaseModel):
    """
    Acción visual emitida hacia React para guiar al usuario durante la conversación (co-navegación).
    Incluye ruta destino, selector `targetId`, efecto spotlight (`animation`), texto de búsqueda y tiempos de espera.
    """

    type: UIActionType
    route: Optional[str] = None
    targetId: Optional[str] = None
    text: Optional[str] = None
    animation: Optional[str] = "pulse-glow"
    badgeText: Optional[str] = None
    scrollIntoView: Optional[bool] = True
    durationMs: Optional[int] = 4500
    delayMs: Optional[int] = 200
    product: Optional[Dict[str, Any]] = None


class IntentType(str, Enum):
    """Taxonomía cerrada de intenciones de negocio clasificables por `structured_extractor.py`."""

    CREAR_PRODUCTO = "CREAR_PRODUCTO"
    ACTUALIZAR_PRECIO = "ACTUALIZAR_PRECIO"
    DESACTIVAR_PRODUCTO = "DESACTIVAR_PRODUCTO"
    ADD_TO_CART = "ADD_TO_CART"
    CONSULTAR_STOCK = "CONSULTAR_STOCK"
    LISTAR_PRODUCTOS = "LISTAR_PRODUCTOS"
    BUSCAR_PRODUCTO = "BUSCAR_PRODUCTO"
    RECOMENDAR_CAFE = "RECOMENDAR_CAFE"
    RECETA_BARISTA = "RECETA_BARISTA"
    RASTREAR_PEDIDO = "RASTREAR_PEDIDO"
    RESETEO_CATALOGO = "RESETEO_CATALOGO"
    CONFIRMAR_ACCION = "CONFIRMAR_ACCION"
    CONVERSACION_GENERAL = "CONVERSACION_GENERAL"


class IntentParameters(BaseModel):
    """Parámetros normalizados extraídos desde lenguaje natural para invocar herramientas de catálogo, barra u órdenes."""

    nombre: Optional[str] = None
    precio: Optional[float] = None
    tueste: Optional[str] = None
    origen: Optional[str] = None
    categoria: Optional[str] = None
    stockInicial: Optional[int] = None
    notasCata: Optional[str] = None
    sku: Optional[str] = None
    query: Optional[str] = None
    notasDeseadas: Optional[str] = None
    numeroOrden: Optional[str] = None
    metodo: Optional[str] = None
    gramos: Optional[float] = None
    cantidad: Optional[int] = 1


class IntentClassification(BaseModel):
    """Resultado validado de clasificación semántica con banderas de privilegio (`requires_admin`, `is_destructive`)."""

    intent: IntentType
    parameters: IntentParameters = Field(default_factory=IntentParameters)
    requires_admin: bool = False
    is_destructive: bool = False
    confidence: float = 1.0


class ToolResult(BaseModel):
    """Contrato estructurado que resume el resultado de ejecución de una herramienta MCP en el turno."""

    tool: str
    success: bool
    payload: Optional[Dict[str, Any]] = None
    error: Optional[str] = None


class ChatRequest(BaseModel):
    """Esquema mínimo de entrada de mensaje conversacional enviado por el cliente."""

    message: str


class ChatResponse(BaseModel):
    """Contrato completo de respuesta de chat incluyendo texto, herramientas, acciones UI y telemetría de riesgo."""

    reply: str
    tool_results: List[ToolResult] = Field(default_factory=list)
    ui_actions: List[UIAction] = Field(default_factory=list)
    toolUsed: Optional[str] = None
    toolData: Optional[Dict[str, Any]] = None
    riskLevel: str = "SAFE"
    riskScore: int = 0
    blockedByShield: bool = False
    auditNotes: List[str] = Field(default_factory=list)
