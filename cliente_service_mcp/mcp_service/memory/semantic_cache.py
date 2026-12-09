"""
Caché semántica y normalizada de respuestas de dos niveles sobre Redis DB 2 (`SemanticResponseCache`).
Particiona las claves por modo (texto/voz), rol verificado, versión de catálogo y hash de carrito,
y valida similitud coseno >= 0.90 sin dependencias externas de embeddings; colabora con `chatbot_agent.py`.
"""

import asyncio
from collections import Counter, OrderedDict
import hashlib
import json
import logging
import math
import re
import time
import unicodedata
from typing import Any, Dict, List, Optional, Set, Tuple

from mcp_service.config import settings

try:
    import redis
except ImportError:
    redis = None

logger = logging.getLogger("mcp-semantic-cache")

# Conservative stopword list: removes pure filler without stripping semantic/entity words
# like "mis", "mi", "cuando", "donde", "cual", "no", "sin", "bajo", "todos".
FILLER_STOPWORDS: frozenset[str] = frozenset({
    "el", "la", "los", "las", "un", "una", "unos", "unas",
    "de", "del", "al", "en", "y", "o", "a", "para", "con",
    "por", "favor", "porfavor", "porfa", "hola", "buenas", "buenos",
    "dias", "tardes", "noches", "gracias", "disculpa", "oye", "oiga",
    "me", "te", "se", "le", "nos", "su", "sus", "tu", "tus", "puedes", "podrias", "puede",
    "dime", "decirme", "indicarme", "indicame", "saber", "quiero",
    "son", "es", "estan", "esta", "hay", "tiene", "tienen",
})

# Canonical synonym map for lightweight zero-dependency semantic equivalence
CANONICAL_SYNONYMS: Dict[str, str] = {
    "formas": "pago",
    "forma": "pago",
    "aceptan": "pago",
    "acepta": "pago",
    "horarios": "horario",
    "abren": "horario",
    "abre": "horario",
    "cierran": "horario",
    "cierra": "horario",
    "apertura": "horario",
    "atencion": "horario",
    "sucursales": "sucursal",
    "locales": "sucursal",
    "local": "sucursal",
    "ubicacion": "sucursal",
    "ubicados": "sucursal",
    "direccion": "sucursal",
    "direcciones": "sucursal",
    "pagos": "pago",
    "pagar": "pago",
    "metodos": "pago",
    "metodo": "pago",
    "tarjetas": "tarjeta",
    "politicas": "politica",
    "devoluciones": "devolucion",
    "cancelaciones": "cancelacion",
    "lealtad": "fidelidad",
    "fidelizacion": "fidelidad",
    "puntos": "fidelidad",
    "membresia": "fidelidad",
    "niveles": "fidelidad",
    "menu": "catalogo",
    "carta": "catalogo",
    "productos": "producto",
    "cafes": "cafe",
    "bebidas": "bebida",
    "calientes": "caliente",
    "frias": "fria",
    "frios": "fria",
    "reposteria": "reposteria",
    "recomiendas": "recomendar",
    "recomienda": "recomendar",
    "recomiendan": "recomendar",
    "recomiendo": "recomendar",
    "recomendamos": "recomendar",
    "recomiendame": "recomendar",
    "recomiendanos": "recomendar",
    "recomendacion": "recomendar",
    "recomendaciones": "recomendar",
    "sugieres": "recomendar",
    "sugiere": "recomendar",
    "sugieren": "recomendar",
    "sugerencias": "recomendar",
    "sugerencia": "recomendar",
    "sugiereme": "recomendar",
    "busco": "buscar",
    "buscas": "buscar",
    "busca": "buscar",
    "buscan": "buscar",
    "buscamos": "buscar",
    "buscame": "buscar",
    "aceptado": "pago",
    "aceptados": "pago",
    "organigrama": "estructura",
    "organizacional": "estructura",
    "equipo": "estructura",
    "precios": "precio",
    "cuesta": "precio",
    "cuestan": "precio",
    "vale": "precio",
    "valen": "precio",
    "existencias": "stock",
    "inventario": "stock",
    "disponibilidad": "stock",
    "contacto": "contacto",
    "telefono": "contacto",
    "correo": "contacto",
}

# Domain anchors that must align to prevent cross-topic false positives
INTENT_ANCHORS: frozenset[str] = frozenset({
    "horario", "sucursal", "pago", "politica", "fidelidad", "contacto", "historia",
    "estructura", "catalogo", "producto", "cafe", "bebida", "caliente", "fria",
    "reposteria", "desayuno", "snack", "stock", "bajo", "receta", "v60", "chemex",
    "aeropress", "espresso", "blend", "mezcla", "recomendar", "buscar", "precio",
    "carrito", "navegar",
})

# Tools whose responses MUST NEVER be cached in shared DB 2
NON_CACHEABLE_TOOLS: frozenset[str] = frozenset({
    "add_to_cart",
    "add_product",
    "create_coffee_product",
    "update_coffee_product",
    "deactivate_coffee_product",
    "request_catalog_reset",
    "confirm_catalog_reset",
    "reset_catalog",
    "update_order_status",
    "ajustar_stock_inventario",
    "reabastecer_cafe",
    "cancelar_orden_pedido",
    "get_my_orders",
    "track_order",
    "list_orders",
    "list_customers",
    "get_sales_metrics",
    "consultar_ordenes_cliente",
    "consultar_cliente_email",
    "consultar_puntos_lealtad",
    "calcular_descuento_fidelidad",
})

CART_DEPENDENT_TERMS: Tuple[str, ...] = (
    "carrito", "carro", "canasta", "mi orden", "mi compra", "llevo",
    "pagar", "checkout", "facturacion", "facturación", "subtotal", "total",
)

PERSONAL_OR_MUTATION_TERMS: Tuple[str, ...] = (
    "mis pedidos", "mi pedido", "mis compras", "mis ordenes", "mis órdenes",
    "orden ", "ord-", "rastrea", "tracking", "agrega", "añade", "anade",
    "quita", "elimina", "borra", "crea ", "crear ", "actualiza", "cambia",
    "resetea", "reset", "confirmo", "proceder", "clientes", "ventas", "ingresos",
    "metricas", "métricas", "dashboard", "mis puntos", "mi nivel", "@",
)

ANAPHORIC_FOLLOWUP_TOKENS: frozenset[str] = frozenset({
    "ese", "esa", "eso", "esos", "esas", "aquel", "aquella", "anterior",
    "segundo", "segunda", "primero", "primera", "tercero", "tercera",
    "ultimo", "ultima", "mismo", "misma", "agregalo", "agregala",
    "ponlo", "ponla", "quitalo", "quitala", "dame", "otro", "otra",
})

CODE_PATTERN = re.compile(r"\b(?:ord|prd|cof|caf)-[a-z0-9-]+\b", re.IGNORECASE)
NUMBER_PATTERN = re.compile(r"\b\d+(?:[.,]\d+)?\b")


def strip_accents(text: str) -> str:
    """Elimina signos diacríticos mediante descomposición Unicode NFKD para normalización léxica determinista."""
    nfkd = unicodedata.normalize("NFKD", text)
    return "".join(ch for ch in nfkd if not unicodedata.combining(ch))


def normalize_query(text: str) -> str:
    """
    Normaliza la consulta preservando códigos con guion (ej. `ord-2026-0001`, `cof-col-hui-01`).
    Elimina signos de puntuación y palabras vacías de relleno (`FILLER_STOPWORDS`) manteniendo intactos
    tokens de negación o entidad ('no', 'sin', 'mis', 'bajo'); si todo fuese relleno conserva los tokens base.
    """
    if not text:
        return ""
    clean = strip_accents(text.lower().strip())
    # Preserva guiones internos en códigos SKU/orden y reemplaza puntuación aislada por espacios
    clean = re.sub(r"(?<![a-z0-9])-|-(?![a-z0-9])", " ", clean)
    clean = re.sub(r"[^a-z0-9\s-]", " ", clean)
    tokens = [tok for tok in clean.split() if tok]
    filtered = [tok for tok in tokens if tok not in FILLER_STOPWORDS]
    # Conserva tokens originales si la limpieza dejó vacía la frase (ej. saludos simples)
    final_tokens = filtered if filtered else tokens
    return " ".join(final_tokens)


def is_cart_dependent_query(text: str) -> bool:
    """Detecta si la consulta depende del estado actual del carrito para incluir `cart_hash` en la llave de caché."""
    norm = strip_accents((text or "").lower())
    return any(term in norm for term in CART_DEPENDENT_TERMS)


def compute_cart_hash(current_cart: Optional[List[Dict[str, Any]]], query_text: str) -> str:
    """
    Calcula un hash SHA-256 compacto (12 hex) del estado del carrito solo cuando la consulta depende de él.
    Parámetros: `current_cart` (ítems de React) y `query_text`. Retorna `'nocart'`, `'empty'` o el hash ordenado.
    """
    if not is_cart_dependent_query(query_text):
        return "nocart"
    if not current_cart:
        return "empty"
    compact = sorted(
        f"{item.get('id', item.get('name', ''))}:{item.get('quantity', 1)}"
        for item in current_cart
        if isinstance(item, dict)
    )
    raw = "|".join(compact)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:12]


# Safe singularization map for irregular/ambiguous Spanish plurals
_SAFE_PLURAL_BASES: Dict[str, str] = {
    "chocolates": "chocolate",
    "panes": "pan",
    "ordenes": "orden",
    "sucursales": "sucursal",
    "metodos": "metodo",
    "formas": "forma",
    "tipos": "tipo",
    "tamanos": "tamano",
    "almendras": "almendra",
    "croissants": "croissant",
    "cappuccinos": "cappuccino",
    "americanos": "americano",
    "espressos": "espresso",
    "expressos": "espresso",
    "lattes": "latte",
    "muffins": "muffin",
    "brownies": "brownie",
}

# Scaffolding/interrogative tokens that carry weak topic signal on their own
_LOW_SIGNAL_TOKENS: frozenset[str] = frozenset({
    "que", "cual", "cuales", "como", "donde", "cuando", "quien", "quienes",
    "cuanto", "cuantos", "cuanta", "cuantas", "disponible", "disponibles",
    "tienen", "tiene", "tienes", "tener", "aceptan", "acepta", "aceptas",
    "hacen", "hace", "haces", "dan", "hay", "ver", "mostrar", "muestra",
    "muestrame", "dime", "venden", "vende", "vendes", "ofrecen", "ofrece",
    "ofreces", "manejan", "maneja", "quiero", "quieres", "quieren", "queremos",
    "necesito", "necesitas", "necesitan", "deseo", "deseas", "desean",
    "sobre", "acerca", "informacion", "info", "detalle", "detalles",
    "opcion", "opciones",
})


def _canonicalize_token(tok: str) -> str:
    """
    Lematizador ligero de español sin dependencias NLP externas para equivalencia de dominio.
    Unifica flexiones verbales frecuentes (ej. recomiendas/sugieres -> recomendar) y plurales regulares
    manteniendo diferenciados los sustantivos propios de cada producto de cafetería.
    """
    if not tok:
        return tok
    if tok in CANONICAL_SYNONYMS:
        return CANONICAL_SYNONYMS[tok]
    if tok in _SAFE_PLURAL_BASES:
        return _SAFE_PLURAL_BASES[tok]
    if tok.startswith(("recomiend", "recomend", "sugier", "suger")):
        return "recomendar"
    if tok.startswith(("busc", "busqu")) and len(tok) >= 5:
        return "buscar"
    if len(tok) >= 5:
        if tok.endswith("es") and tok[:-2] in (CANONICAL_SYNONYMS.keys() | INTENT_ANCHORS):
            return CANONICAL_SYNONYMS.get(tok[:-2], tok[:-2])
        if tok.endswith("s") and not tok.endswith(("ss", "us", "is", "es")):
            singular = tok[:-1]
            if singular in CANONICAL_SYNONYMS:
                return CANONICAL_SYNONYMS[singular]
            if singular in INTENT_ANCHORS:
                return singular
            # Plural regular seguro terminado en vocal/consonante + 's' (excluye conjugaciones verbales ambiguas)
            if tok.endswith(("as", "os", "ts", "ns", "ls", "rs")):
                return singular
        if tok.endswith(("tes", "fes")) and len(tok) >= 6:
            return tok[:-1]
    return tok


_SHORT_PRODUCT_NOUNS: frozenset[str] = frozenset({"pan", "te", "ron", "gin", "uva"})


def _distinctive_nouns(tokens: Set[str] | List[str]) -> Set[str]:
    """
    Extrae sustantivos distintivos de producto/entidad fuera de `INTENT_ANCHORS` y `_LOW_SIGNAL_TOKENS`.
    Sirve como barrera anti-colisión para no confundir consultas sobre productos distintos (ej. brownie vs croissant).
    """
    result: Set[str] = set()
    for t in tokens:
        if t in _LOW_SIGNAL_TOKENS:
            continue
        canon = _canonicalize_token(t)
        if canon in INTENT_ANCHORS:
            continue
        if len(t) >= 4 or canon in _SHORT_PRODUCT_NOUNS:
            result.add(canon)
    return result


def _extract_entities(raw_text: str, normalized_text: str) -> Tuple[Set[str], Set[str], Set[str]]:
    """
    Extrae la tupla `(codes, numbers, anchors)` de la consulta para verificación exacta cero falsos positivos.
    Garantiza que diferencias en números, códigos SKU/ORD o anclas de intención bloqueen el hit semántico.
    """
    norm_raw = strip_accents((raw_text or "").lower())
    codes = set(CODE_PATTERN.findall(norm_raw))
    numbers = set(NUMBER_PATTERN.findall(norm_raw))
    tokens = normalized_text.split()
    canon_tokens = {_canonicalize_token(t) for t in tokens}
    anchors = canon_tokens & INTENT_ANCHORS
    return codes, numbers, anchors


def compute_query_vector(normalized_text: str) -> Dict[str, float]:
    """
    Construye un vector disperso normalizado L2 en Python puro para similitud coseno O(k).
    Combina conceptos canónicos, palabras originales, 4-gramas de caracteres y firma ordenada
    para lograr similitud >= 0.90 en paráfrasis reales y < 0.60 entre entidades distintas.
    """
    if not normalized_text:
        return {}

    # Paso 1: Tokenizar y canonicalizar conceptos filtrando conectores interrogativos de baja señal
    weights: Counter[str] = Counter()
    tokens = normalized_text.split()
    canon_tokens = [_canonicalize_token(t) for t in tokens]

    meaningful_canon = [
        ct for t, ct in zip(tokens, canon_tokens)
        if t not in _LOW_SIGNAL_TOKENS or ct in INTENT_ANCHORS
    ]
    if not meaningful_canon:
        meaningful_canon = canon_tokens

    # Paso 2: Ponderar conceptos canónicos únicos (sin inflar repeticiones), tokens y subpalabras g4
    seen_concepts: Set[str] = set()
    for tok, ctok in zip(tokens, canon_tokens):
        is_low = tok in _LOW_SIGNAL_TOKENS and ctok not in INTENT_ANCHORS
        if is_low:
            weights[f"c:{ctok}"] = max(weights.get(f"c:{ctok}", 0.0), 0.15)
            continue

        is_anchor = ctok in INTENT_ANCHORS
        # Limita el peso del concepto a una ocurrencia única para evitar sesgos por sinónimos repetidos
        if ctok not in seen_concepts:
            seen_concepts.add(ctok)
            weights[f"c:{ctok}"] += 2.4 if is_anchor else 2.6
            weights[f"w:{tok}"] += 0.25
            padded = f"_{ctok}_"
            if len(padded) >= 4:
                for i in range(len(padded) - 3):
                    weights[f"g4:{padded[i:i+4]}"] += 0.14

    # Paso 3: Añadir firma canónica ordenada independiente del orden sintáctico de palabras
    if meaningful_canon:
        sig = "+".join(sorted(set(meaningful_canon)))
        weights[f"sig:{sig}"] += 1.6

    # Paso 4: Aplicar normalización L2 para cálculo directo de similitud coseno por producto punto
    norm_sq = sum(v * v for v in weights.values())
    if norm_sq <= 0:
        return {}
    inv_norm = 1.0 / math.sqrt(norm_sq)
    return {k: round(v * inv_norm, 6) for k, v in weights.items()}


def cosine_similarity(vec_a: Dict[str, float], vec_b: Dict[str, float]) -> float:
    """Calcula la similitud coseno entre dos vectores dispersos L2-normalizados iterando sobre el vector menor."""
    if not vec_a or not vec_b:
        return 0.0
    if len(vec_a) > len(vec_b):
        vec_a, vec_b = vec_b, vec_a
    return sum(val * vec_b.get(key, 0.0) for key, val in vec_a.items())


def is_cacheable_query(
    user_message: str,
    history: Optional[List[Dict[str, str]]] = None,
) -> bool:
    """
    Guardia previa que determina si una consulta es elegible para caché compartida en Redis DB 2.
    Rechaza consultas privadas/mutantes, códigos explícitos (`ORD-`, `PRD-`) y seguimientos anafóricos con historial.
    """
    if not user_message or len(user_message.strip()) < 2:
        return False
    norm_raw = strip_accents(user_message.lower())
    if any(term in norm_raw for term in PERSONAL_OR_MUTATION_TERMS):
        return False
    if CODE_PATTERN.search(norm_raw):
        return False
    if history:
        toks = set(re.findall(r"[a-z0-9]+", norm_raw))
        if toks & ANAPHORIC_FOLLOWUP_TOKENS:
            return False
    return True


def is_cacheable_response(
    user_message: str,
    tool_used: Optional[str],
    tool_results: Optional[List[Dict[str, Any]]],
    blocked_by_shield: bool,
    history: Optional[List[Dict[str, str]]] = None,
) -> bool:
    """
    Guardia posterior a la ejecución que prohíbe almacenar respuestas bloqueadas, privadas o con mutaciones.
    Impide envenenamiento de caché (`cache poisoning`) por fallos `PERMISSION_DENIED` o herramientas `NON_CACHEABLE_TOOLS`.
    """
    if blocked_by_shield:
        return False
    if not is_cacheable_query(user_message, history=history):
        return False
    if tool_used and tool_used in NON_CACHEABLE_TOOLS:
        return False
    for tr in tool_results or []:
        t_name = str(tr.get("tool") or "")
        if t_name in NON_CACHEABLE_TOOLS:
            return False
        if tr.get("error") == "PERMISSION_DENIED":
            return False
    return True


class SemanticResponseCache:
    """
    Caché híbrida de respuestas sobre Redis DB 2 (Exacta O(1) + Semántica Coseno >= 0.90) con fallback LRU local.
    Aísla estrictamente cada entrada por modo (voz/texto), rol RBAC, versión del catálogo y estado de carrito.
    """

    def __init__(
        self,
        redis_host: Optional[str] = None,
        redis_port: Optional[int] = None,
        redis_client: Optional[Any] = None,
        similarity_threshold: Optional[float] = None,
    ):
        """Inicializa configuración Redis DB 2, umbral semántico y estructuras LRU acotadas de respaldo."""
        self.host = redis_host or settings.REDIS_HOST
        self.port = redis_port or settings.REDIS_PORT
        self._client = redis_client
        self._connect_attempted_at: float = 0.0
        self.threshold = (
            similarity_threshold
            if similarity_threshold is not None
            else settings.SEMANTIC_CACHE_THRESHOLD
        )
        self._local_exact: OrderedDict[str, Tuple[float, Dict[str, Any]]] = OrderedDict()
        self._local_buckets: Dict[str, List[Dict[str, Any]]] = {}
        self._max_local = 256
        self._max_bucket_entries = 40

    def _get_redis(self) -> Optional[Any]:
        """Conecta al pool Redis DB 2 respetando cooldown de 15s entre fallos para no degradar latencia."""
        if self._client is not None:
            return self._client
        if redis is None:
            return None
        now = time.monotonic()
        if (now - self._connect_attempted_at) < 15.0 and self._connect_attempted_at > 0:
            return None
        self._connect_attempted_at = now
        try:
            if settings.REDIS_URL:
                r = redis.Redis.from_url(
                    settings.REDIS_URL,
                    db=2,
                    decode_responses=True,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
            else:
                pool = redis.ConnectionPool(
                    host=self.host,
                    port=self.port,
                    db=2,
                    decode_responses=True,
                    max_connections=32,
                    socket_connect_timeout=0.5,
                    socket_timeout=0.5,
                )
                r = redis.Redis(connection_pool=pool)
            r.ping()
            self._client = r
            logger.info("Redis Semantic Cache (DB 2) connected to %s:%s", self.host, self.port)
            return self._client
        except Exception as exc:
            logger.warning("Redis DB 2 unreachable (%s). Using local LRU fallback.", exc)
            return None

    @staticmethod
    def _normalize_role(user_role: Optional[str]) -> str:
        """Normaliza el rol RBAC a una de tres particiones fijas para evitar contaminación cruzada entre roles."""
        up = (user_role or "ROLE_CUSTOMER").strip().upper()
        if "ADMIN" in up:
            return "ROLE_ADMIN"
        if "BARISTA" in up:
            return "ROLE_BARISTA"
        return "ROLE_CUSTOMER"

    @classmethod
    def build_keys(
        cls,
        user_message: str,
        user_role: Optional[str],
        catalog_version: str,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        voice_mode: bool = False,
    ) -> Tuple[str, str, str]:
        """
        Genera las llaves compuestas `(exact_key, bucket_key, norm_q)` para Redis DB 2.
        Aísla modo (`voice`/`text`), rol normalizado, versión de catálogo y hash de carrito.
        """
        role_norm = cls._normalize_role(user_role)
        mode_tag = "voice" if voice_mode else "text"
        cat_ver = hashlib.sha256((catalog_version or "0").encode("utf-8")).hexdigest()[:10]
        cart_hash = compute_cart_hash(current_cart, user_message)
        norm_q = normalize_query(user_message)
        q_hash = hashlib.sha256(norm_q.encode("utf-8")).hexdigest()[:24]
        exact_key = f"coffee:cache:exact:{mode_tag}:{role_norm}:{cat_ver}:{cart_hash}:{q_hash}"
        bucket_key = f"coffee:cache:bucket:{mode_tag}:{role_norm}:{cat_ver}:{cart_hash}"
        return exact_key, bucket_key, norm_q

    def lookup(
        self,
        user_message: str,
        user_role: Optional[str],
        catalog_version: str,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        history: Optional[List[Dict[str, str]]] = None,
        voice_mode: bool = False,
    ) -> Optional[Tuple[Dict[str, Any], str, float]]:
        """
        Busca una coincidencia exacta O(1) o semántica (similitud >= 0.90) en Redis DB 2 o LRU local.
        Retorna `(payload, 'HIT_EXACT' | 'HIT_SEMANTIC', score)` o `None` ante miss o consulta no cacheable.
        """
        # Paso 1: Verificar configuración habilitada, elegibilidad de consulta y construir llaves particionadas
        if not settings.SEMANTIC_CACHE_ENABLED:
            return None
        if not is_cacheable_query(user_message, history=history):
            return None

        exact_key, bucket_key, norm_q = self.build_keys(
            user_message, user_role, catalog_version, current_cart, voice_mode=voice_mode
        )
        if not norm_q:
            return None

        # Paso 2: Intentar hit exacto O(1) en Redis DB 2 o caché local antes de vectorizar
        r = self._get_redis()
        if r:
            try:
                raw = r.get(exact_key)
                if raw:
                    return json.loads(raw), "HIT_EXACT", 1.0
            except Exception as exc:
                logger.debug("Redis DB 2 exact get failed: %s", exc)
        else:
            local_hit = self._local_exact.get(exact_key)
            if local_hit:
                exp, payload = local_hit
                if time.monotonic() <= exp:
                    self._local_exact.move_to_end(exact_key)
                    return payload, "HIT_EXACT", 1.0
                self._local_exact.pop(exact_key, None)

        # Paso 3: Vectorizar consulta y cargar candidatos exclusivamente del bucket (rol, versión, carrito)
        query_vec = compute_query_vector(norm_q)
        if not query_vec:
            return None

        q_codes, q_nums, q_anchors = _extract_entities(user_message, norm_q)
        q_tokens = set(norm_q.split())

        candidates: List[Dict[str, Any]] = []
        if r:
            try:
                raw_entries = r.hvals(bucket_key)
                for raw_e in raw_entries:
                    try:
                        candidates.append(json.loads(raw_e))
                    except Exception:
                        pass
            except Exception as exc:
                logger.debug("Redis DB 2 bucket hvals failed: %s", exc)
        else:
            now = time.monotonic()
            candidates = [e for e in self._local_buckets.get(bucket_key, []) if e.get("_exp", 0) > now]

        # Paso 4: Evaluar candidatos aplicando guardias estrictas anti-falsos positivos y coseno >= umbral
        best_score = 0.0
        best_payload: Optional[Dict[str, Any]] = None
        for entry in candidates:
            if entry.get("norm_q") == norm_q:
                return entry.get("payload"), "HIT_EXACT", 1.0

            c_codes = set(entry.get("codes") or [])
            c_nums = set(entry.get("numbers") or [])
            c_anchors = set(entry.get("anchors") or [])
            # Bloqueo estricto si difieren códigos, números o anclas de intención del dominio
            if q_codes != c_codes or q_nums != c_nums:
                continue
            if (q_anchors or c_anchors) and q_anchors != c_anchors:
                continue

            # Protección de sustantivos distintivos (ej. no cruzar "americano" con "cappuccino" ni "croissant" con "brownie")
            c_tokens = set(entry.get("tokens") or [])
            q_distinct = _distinctive_nouns(q_tokens)
            c_distinct = _distinctive_nouns(c_tokens)
            if q_distinct != c_distinct:
                # Permite coincidencia solo si cada sustantivo divergente tiene equivalencia tipográfica >= 0.72
                unmatched_q = [
                    qt for qt in q_distinct
                    if qt not in c_distinct and not any(
                        cosine_similarity(compute_query_vector(qt), compute_query_vector(ct)) >= 0.72
                        for ct in c_distinct
                    )
                ]
                unmatched_c = [
                    ct for ct in c_distinct
                    if ct not in q_distinct and not any(
                        cosine_similarity(compute_query_vector(qt), compute_query_vector(ct)) >= 0.72
                        for qt in q_distinct
                    )
                ]
                if unmatched_q or unmatched_c:
                    continue

            sim = cosine_similarity(query_vec, entry.get("vector") or {})
            if sim >= self.threshold and sim > best_score:
                best_score = sim
                best_payload = entry.get("payload")

        if best_payload is not None:
            return best_payload, "HIT_SEMANTIC", round(best_score, 4)

        return None

    async def alookup(
        self,
        user_message: str,
        user_role: Optional[str],
        catalog_version: str,
        current_cart: Optional[List[Dict[str, Any]]] = None,
        history: Optional[List[Dict[str, str]]] = None,
        voice_mode: bool = False,
    ) -> Optional[Tuple[Dict[str, Any], str, float]]:
        """Wrapper asíncrono (`asyncio.to_thread`) para consulta de caché semántica sin bloquear el event loop."""
        return await asyncio.to_thread(
            self.lookup, user_message, user_role, catalog_version, current_cart, history, voice_mode
        )

    def store(
        self,
        user_message: str,
        user_role: Optional[str],
        catalog_version: str,
        payload: Dict[str, Any],
        current_cart: Optional[List[Dict[str, Any]]] = None,
        history: Optional[List[Dict[str, str]]] = None,
        ttl_seconds: Optional[int] = None,
        voice_mode: bool = False,
    ) -> bool:
        """
        Almacena la respuesta validada tanto en la clave exacta como en el bucket semántico de Redis DB 2.
        Retorna `False` si la respuesta está excluida por políticas de privacidad, mutación o bloqueo de escudo.
        """
        # Paso 1: Aplicar guardia post-ejecución para impedir cachear respuestas sensibles, mutantes o bloqueadas
        if not settings.SEMANTIC_CACHE_ENABLED:
            return False
        if not is_cacheable_response(
            user_message=user_message,
            tool_used=payload.get("tool_used"),
            tool_results=payload.get("tool_results"),
            blocked_by_shield=bool(payload.get("blocked_by_shield", False)),
            history=history,
        ):
            return False

        exact_key, bucket_key, norm_q = self.build_keys(
            user_message, user_role, catalog_version, current_cart, voice_mode=voice_mode
        )
        if not norm_q:
            return False

        # Paso 2: Precalcular vector, códigos, números y anclas de la entrada para búsquedas futuras O(k)
        ttl = ttl_seconds or settings.SEMANTIC_CACHE_TTL_SECONDS
        vec = compute_query_vector(norm_q)
        codes, numbers, anchors = _extract_entities(user_message, norm_q)
        entry = {
            "norm_q": norm_q,
            "tokens": norm_q.split(),
            "vector": vec,
            "codes": sorted(codes),
            "numbers": sorted(numbers),
            "anchors": sorted(anchors),
            "payload": payload,
        }

        # Paso 3: Persistir atómicamente mediante pipeline en Redis DB 2 con TTL compartido
        r = self._get_redis()
        if r:
            try:
                pipe = r.pipeline()
                pipe.set(exact_key, json.dumps(payload, ensure_ascii=False), ex=ttl)
                field_id = hashlib.sha256(norm_q.encode("utf-8")).hexdigest()[:16]
                pipe.hset(bucket_key, field_id, json.dumps(entry, ensure_ascii=False))
                pipe.expire(bucket_key, ttl)
                pipe.execute()
                return True
            except Exception as exc:
                logger.debug("Redis DB 2 store failed: %s", exc)

        # Paso 4: Respaldo acotado en memoria LRU/bucket si Redis no está disponible
        if exact_key in self._local_exact:
            self._local_exact.move_to_end(exact_key)
        self._local_exact[exact_key] = (time.monotonic() + ttl, payload)
        while len(self._local_exact) > self._max_local:
            self._local_exact.popitem(last=False)

        bucket = self._local_buckets.setdefault(bucket_key, [])
        entry_local = dict(entry)
        entry_local["_exp"] = time.monotonic() + ttl
        bucket[:] = [e for e in bucket if e.get("norm_q") != norm_q and e.get("_exp", 0) > time.monotonic()]
        bucket.append(entry_local)
        if len(bucket) > self._max_bucket_entries:
            del bucket[: len(bucket) - self._max_bucket_entries]
        return True

    async def astore(
        self,
        user_message: str,
        user_role: Optional[str],
        catalog_version: str,
        payload: Dict[str, Any],
        current_cart: Optional[List[Dict[str, Any]]] = None,
        history: Optional[List[Dict[str, str]]] = None,
        ttl_seconds: Optional[int] = None,
        voice_mode: bool = False,
    ) -> bool:
        """Wrapper asíncrono sin bloqueo para almacenar respuestas en segundo plano desde `chatbot_agent.py`."""
        return await asyncio.to_thread(
            self.store, user_message, user_role, catalog_version, payload, current_cart, history, ttl_seconds, voice_mode
        )

    def clear_all(self) -> None:
        """Vacía caché local y ejecuta `flushdb` sobre Redis DB 2 (utilizado para limpiar estado en tests)."""
        self._local_exact.clear()
        self._local_buckets.clear()
        r = self._get_redis()
        if r:
            try:
                r.flushdb()
            except Exception:
                pass


# Singleton global compartido por el orquestador conversacional
semantic_cache = SemanticResponseCache()
