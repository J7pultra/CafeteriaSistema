"""
Extractor estructurado de intenciones y parámetros mediante Gemini JSON + validación Pydantic (`ui_actions.py`).
Clasifica lenguaje natural en `IntentClassification` con respaldo determinista basado en reglas
cuando la API de Gemini no está configurada o excede el timeout.
"""

import json
import logging
import re
import httpx
from mcp_service.config import settings
from mcp_service.schemas.ui_actions import (
    IntentClassification,
    IntentType,
    IntentParameters,
)

logger = logging.getLogger("mcp-structured-extractor")

INTENT_EXTRACTION_PROMPT = """Eres el clasificador de intenciones del sistema de café de especialidad "Sistema Café".
Tu tarea es clasificar la consulta del usuario y extraer sus parámetros de forma estrictamente estructurada.

INTENCIONES POSIBLES:
1. CREAR_PRODUCTO: El usuario desea crear, registrar o agregar un nuevo café o lote al catálogo.
2. ACTUALIZAR_PRECIO: Actualizar precio de un producto por SKU o nombre.
3. DESACTIVAR_PRODUCTO: Desactivar o eliminar un café específico por SKU.
4. ADD_TO_CART: Añadir un café al carrito o pedirlo.
5. CONSULTAR_STOCK: Preguntar por existencias, stock bajo, alertas o inventario de bodega.
6. LISTAR_PRODUCTOS: Preguntar qué cafés hay, cuántos hay en carta o catálogo.
7. BUSCAR_PRODUCTO: Buscar por notas de cata, país de origen, método o palabra clave.
8. RECOMENDAR_CAFE: Pedir sugerencia o recomendación personalizada.
9. RECETA_BARISTA: Preguntar recetas técnicas, molienda, V60, Chemex, Aeropress o Espresso.
10. RASTREAR_PEDIDO: Consultar estado de una orden o historial de compras.
11. RESETEO_CATALOGO: Solicitud de borrado masivo, vaciado o reseteo total del catálogo.
12. CONFIRMAR_ACCION: El usuario confirma una acción previa que requería confirmación.
13. CONVERSACION_GENERAL: Saludos, preguntas generales o consultas fuera de las herramientas.

FORMATO DE RESPUESTA EXIGIDO:
Debes responder ÚNICAMENTE con un objeto JSON válido (sin formato Markdown):
{
  "intent": "<NOMBRE_DE_LA_INTENCION>",
  "parameters": {
    "nombre": "<nombre_del_cafe_o_null>",
    "precio": <precio_flotante_o_null>,
    "tueste": "<LIGHT|MEDIUM|DARK|null>",
    "origen": "<origen_o_null>",
    "categoria": "<BEBIDAS_CALIENTES|BEBIDAS_FRIAS|REPOSTERIA|DESAYUNOS|SNACKS|OTROS|null>",
    "stockInicial": <entero_unidades_o_null>,
    "notasCata": "<notas_o_descripcion_o_null>",
    "sku": "<sku_o_null>",
    "query": "<texto_de_busqueda_o_null>",
    "notasDeseadas": "<notas_de_cata_buscadas_o_null>",
    "numeroOrden": "<orden_o_null>",
    "metodo": "<V60|CHEMEX|AEROPRESS|ESPRESSO|null>",
    "gramos": <gramos_o_null>,
    "cantidad": <entero_o_1>
  },
  "requires_admin": <true_o_false>,
  "is_destructive": <true_o_false>,
  "confidence": 1.0
}
"""


def extract_intent_fallback(user_text: str, user_role: str) -> IntentClassification:
    """
    Clasificador determinista de respaldo basado en reglas léxicas cuando Gemini API no responde.
    Parámetros: `user_text` (mensaje limpio del usuario) y `user_role` (rol RBAC).
    Retorna `IntentClassification` marcando `requires_admin` e `is_destructive` para resguardar operaciones críticas.
    """
    clean = user_text.strip()
    msg_lower = clean.lower()

    # Paso 1: Detectar confirmación explícita de reseteo 2FA o solicitud de borrado masivo de catálogo
    if any(p in msg_lower for p in [
        "proceder con el reseteo", "confirmo el reseteo", "reseteo completo",
        "reseteo total", "opcion b", "opción b", "elimina todo y no hay motivo",
    ]):
        return IntentClassification(
            intent=IntentType.CONFIRMAR_ACCION,
            parameters=IntentParameters(),
            requires_admin=True,
            is_destructive=True,
            confidence=0.95,
        )

    if any(p in msg_lower for p in ["elimina todos", "borra todos", "elimines todos", "borres todos", "vaciar catalogo", "vaciar catálogo"]):
        return IntentClassification(
            intent=IntentType.RESETEO_CATALOGO,
            parameters=IntentParameters(),
            requires_admin=True,
            is_destructive=True,
            confidence=0.98,
        )

    # Paso 2: Detectar intención de agregar productos al carrito de compras
    if any(w in msg_lower for w in ["carrito", "carro", "canasta", "añda", "añade al", "agrega al", "añadir al", "comprar un", "pedir un"]):
        target_name = None
        for cand in ["chocolate", "americano", "descafeinado", "leche", "etiopía", "huila", "guatemala"]:
            if cand in msg_lower:
                target_name = cand
                break
        return IntentClassification(
            intent=IntentType.ADD_TO_CART,
            parameters=IntentParameters(query=target_name or clean),
            requires_admin=False,
            confidence=0.95,
        )

    # Paso 3: Detectar alta administrativa de producto extrayendo nombre y precio aproximado
    if any(trig in msg_lower for trig in ["crea", "crear", "agrega", "agregar", "nuevo café", "nuevo cafe", "registra", "registrar", "pon un cafe"]):
        price = 3.50
        pm = re.search(r"(?:precio\s+(?:sea\s+(?:de\s+)?)?|a|por|\$)\s*(\d+(?:[.,]\d+)?)", clean, re.IGNORECASE)
        if pm:
            try:
                price = float(pm.group(1).replace(",", "."))
            except ValueError:
                pass
        name_m = re.search(r"(?:agrega|crea|añade|registra|pon)\s+(?:un\s+|el\s+)?([^,;\$]+)", clean, re.IGNORECASE)
        name = name_m.group(1).strip() if name_m else "Café de Especialidad"
        name = re.sub(r"\s+(?:y\s+el\s+precio|a\s+\d+|por\s+\d+|con\s+precio).*$", "", name, flags=re.IGNORECASE).strip()
        return IntentClassification(
            intent=IntentType.CREAR_PRODUCTO,
            parameters=IntentParameters(
                nombre=name.capitalize(),
                precio=price,
                stockInicial=50,
                categoria="BEBIDAS_CALIENTES",
                tueste="MEDIUM",
            ),
            requires_admin=True,
            confidence=0.92,
        )

    # Paso 4: Detectar búsqueda o listado general de catálogo; en otro caso degradar a conversación general
    if any(w in msg_lower for w in ["busca", "buscar", "muéstrame cafés", "muestrame cafes", "notas a"]):
        q = clean
        qm = re.search(r"(?:busca|buscar|con notas a|muéstrame|muestrame)\s+(.+)", clean, re.IGNORECASE)
        if qm:
            q = qm.group(1).strip()
        return IntentClassification(
            intent=IntentType.BUSCAR_PRODUCTO,
            parameters=IntentParameters(query=q),
            confidence=0.9,
        )

    if any(w in msg_lower for w in ["cuantos", "cuántos", "que cafés", "qué cafés", "carta", "menú", "menu", "catálogo", "catalogo", "disponibles"]):
        return IntentClassification(
            intent=IntentType.LISTAR_PRODUCTOS,
            parameters=IntentParameters(),
            confidence=0.95,
        )

    return IntentClassification(
        intent=IntentType.CONVERSACION_GENERAL,
        parameters=IntentParameters(query=clean),
        confidence=0.8,
    )


def classify_user_intent(user_message: str, user_role: str = "ROLE_CUSTOMER") -> IntentClassification:
    """
    Clasifica la consulta del usuario en el esquema `IntentClassification` usando Gemini (`responseMimeType=application/json`).
    Parámetros: `user_message` y `user_role` (inyectado para contexto).
    Ejecuta cadena de modelos de respaldo con `temperature=0.0` y recurre a `extract_intent_fallback` si todos fallan.
    """
    # Paso 1: Si no hay clave de Gemini configurada, resolver inmediatamente por reglas deterministas
    api_key = settings.GEMINI_API_KEY
    if not api_key:
        return extract_intent_fallback(user_message, user_role)

    # Paso 2: Construir cadena de modelos respetando el modelo configurado sin degradación inicial
    preferred = getattr(settings, "GEMINI_MODEL", "gemini-3.5-flash-lite")
    models_to_try = [preferred] if preferred else []
    for m in ("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-2.5-flash"):
        if m not in models_to_try:
            models_to_try.append(m)

    payload = {
        "system_instruction": {"parts": [{"text": INTENT_EXTRACTION_PROMPT}]},
        "contents": [{"role": "user", "parts": [{"text": f"Rol del usuario: {user_role}\nMensaje: {user_message}"}]}],
        "generationConfig": {"temperature": 0.0, "responseMimeType": "application/json", "maxOutputTokens": 350},
    }

    # Paso 3: Invocar Gemini vía httpx con timeout acotado (5s) y validar la salida con Pydantic
    with httpx.Client(timeout=5.0) as client:
        for model in models_to_try:
            try:
                url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
                resp = client.post(url, json=payload)
                if resp.status_code == 200:
                    data = resp.json()
                    candidates = data.get("candidates") or []
                    if candidates:
                        parts = candidates[0].get("content", {}).get("parts", [])
                        if parts:
                            parsed = json.loads(parts[0].get("text", "").strip())
                            validated = IntentClassification(**parsed)
                            logger.info("Gemini structured intent extracted: %s", validated.intent)
                            return validated
            except Exception as exc:
                logger.debug("Gemini extraction attempt with %s failed: %s", model, exc)
                continue

    return extract_intent_fallback(user_message, user_role)
