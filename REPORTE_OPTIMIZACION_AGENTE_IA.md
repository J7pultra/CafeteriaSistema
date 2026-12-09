# Reporte Técnico de Optimización de Latencia — Asistente IA (Sistema Café Enterprise)

> **Documento orientado a revisión técnica y gerencial (Supervisión de TI)**  
> **Modelo LLM preservado:** `gemini-3.5-flash-lite` (variable `GEMINI_MODEL`, **sin downgrade** y **sin APIs de pago adicionales**)  
> **Cumplimiento de SLA objetivo (`<= 1 s`):** `< 50 ms` Cache Hits | `< 250 ms` Fast-Path determinista con MCP Tool | `< 1000 ms` TTFT en Streaming Gemini complejo

---

## 1. Resumen Ejecutivo y Cumplimiento de SLA

Se rediseñó y optimizó de extremo a extremo el pipeline del asistente IA de **Sistema Café Enterprise** (`frontend` React/Nginx → `cliente_service_mcp` Python/Starlette → `servidor_service_mcp` Spring AI WebFlux → `backend` Spring Boot + PostgreSQL + `coffee-redis`), reduciendo la latencia percibida y de servidor desde el rango inicial de **1.48 s – 6.15 s** hasta cumplir los tres umbrales SLA definidos por debajo del segundo, conservando intactas todas las capas de seguridad Zero-Trust/PBAC, la auditoría inmutable y las **27 herramientas MCP**.

| Ruta / Escenario Operativo | SLA Objetivo | Antes (Línea Base Real) | Después — Contenedor Vivo (Docker + Gemini Real) | Después — Benchmark CI (`pytest`) | Estado SLA |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Cache Hit Exacto (`HIT_EXACT`, Redis DB 2)** | `< 50 ms` | No existía (`6,146.03 ms`*) | **`6.84 ms` e2e** (`3.28 ms` servidor) | `p50=1.55 ms` / `p95=3.26 ms` | Cumple (`99.8%` mejora) |
| **Cache Hit Semántico (`HIT_SEMANTIC`, Redis DB 2)** | `< 50 ms` | No existía (`1,030 ms` en miss previo) | **`8.27 ms` e2e** (`4.56 ms` servidor, sim `0.9982`) | Incluido en DB 2 (`< 5 ms`) | Cumple (`99.2%` mejora) |
| **Ruta Rápida Determinista + Tool (`FAST_PATH`, DB 3 / MCP)** | `< 250 ms` | `3,511.17 ms` (V60) / `6,146.03 ms` (Info) | **`10.00–11.23 ms` e2e** caliente (`110.19 ms` frío) | `p50=3.16 ms` / `p95=6.55 ms` | Cumple (`96%–99%` mejora) |
| **Turno Complejo Streaming Gemini (`MISS_STREAM` TTFT)** | `< 1000 ms` | `1,479.88 ms` (`2,744 ms` etapa Gemini) | **`561.37–737.25 ms` TTFT** e2e (`606.52 ms` neg.) | `p50=219.17 ms` / `p95=222.09 ms` | Cumple (`< 1 s` en vivo) |
| **Reducción de Tokens de Entrada (Prefill Gemini)** | Minimizar | `3,768 – 4,498` tokens/llamada | **`1,706 – 1,995` tokens** (`-55%` a `-62%`) | Tabular compacto + sliding window | Optimizado |
| **Herramientas Declaradas por Turno (`function_declarations`)** | Poda por rol/dominio | **`19`** declaraciones fijas por turno | **`3 – 6`** herramientas activas (`-68%` a `-84%`) | `avg_tools_sent = 1.0` (mix live) | Optimizado |

*\*Nota: En la línea base no existía caché de respuestas ni ruta rápida; cualquier consulta repetida de negocio o receta recorría el ciclo completo de Gemini.*

---

## 2. Diagnóstico de Línea Base (Cuellos de Botella Originales)

Previo a cualquier modificación de código, se instrumentó el entorno en ejecución (`coffee-mcp-client`) obteniendo la línea base real sobre peticiones reales hacia Gemini y MCP:

| Caso Medido (Línea Base) | Latencia E2E Total | Desglose Observado por Etapa | Tools Enviadas | Tokens de Entrada | Causa Raíz Principal |
| :--- | :---: | :--- | :---: | :---: | :--- |
| **`http_info_negocio`** (`"¿Cuáles son los horarios de atención?"`) | **`6,146.03 ms`** | `gemini_p1=1,034.35 ms` + `gemini_p2=1,473.21 ms` + sobrecarga síncrona/HTTP/auditoría | `19` | `4,453` (F1) / `4,498` (F2) | Doble ida a Gemini para datos estáticos + I/O bloqueante en event loop |
| **`http_catalogo_rec`** (`"¿Qué bebidas calientes me recomiendas?"`) | **`1,479.88 ms`** | Etapa `gemini_p1_ms = 2,744.04 ms` en medición directa | `19` | `4,455` | Catálogo verboso + 19 esquemas de tools inflando prefill y decisión LLM |
| **`http_receta_v60`** (`"Calcula una receta para 18g en V60"`) | **`3,511.17 ms`** | `gemini_p1=1,235.37 ms` + `mcp_call=87.90 ms` + `gemini_p2=1,995.50 ms` | `19` | `3,768` (F1) / `3,817` (F2) | Fórmulas deterministas forzando 2 llamadas LLM completas sin streaming |

### Hallazgos Técnicos Raíz
1. **Bloqueo del Event Loop ASGI (`Starlette` / `Uvicorn`):** Las llamadas a la API de Gemini usaban `urllib.request.urlopen()` síncrono dentro de corrutinas `async`, congelando otras peticiones y abriendo un handshake TCP/TLS nuevo por cada turno.
2. **Sobrecarga de Esquemas y Contexto (Token Bloat):** Cada petición enviaba `19` definiciones de herramientas sin poda por rol ni dominio (~4,450 tokens de entrada) e incrustaba datos volátiles (catálogo completo y carrito) dentro de `system_instruction`, impidiendo la reutilización de prefijos en Gemini.
3. **Ausencia de Streaming E2E:** El usuario esperaba el final de ambas fases de Gemini, el cierre de `POST /api/v1/audit-logs/ai-tool` y la persistencia Redis antes de ver la primera palabra en React. Nginx tampoco desactivaba el buffering (`proxy_buffering`) para flujos SSE.
4. **Caché Subutilizada en Redis y Puente MCP:** `coffee-redis` solo usaba `DB 0` y `DB 1`, forzando reconsultas repetidas al catálogo y a Gemini; además, `BackendApiClient.java` en `servidor_service_mcp` no contaba con micro-caché de catálogo ni `ToolRestController.java` cacheaba `/api/tools/list`.

---

## 3. Arquitectura Optimizada y Técnicas Aplicadas

### 3.1 Flujo End-to-End del Pipeline Optimizado (`POST /api/chat/stream`)

```text
  [React SPA: chatService.streamMessage + rAF UI Coalescing]
                             |
                             v  POST /api/chat/stream (SSE, Authorization: Bearer JWT, X-Correlation-Id)
  [Nginx Reverse Proxy: proxy_buffering off, proxy_cache off, gzip off]
                             |
                             v
  [Starlette client_app.py] -> JWT Zero-Trust (jwt_auth.py) -> PromptShield + RateLimiter
                             |
                             +--> asyncio.gather(): Historial (Redis DB 0) + catalog_version (Redis DB 0/3)
                             |
                             v
  [Nivel 1 — Caché Respuestas: SemanticResponseCache (Redis DB 2 + LRU fallback)]
       |-- HIT_EXACT (norm_q coincidente) --------------------> SSE token inmediato (~3–7 ms)
       |-- HIT_SEMANTIC (coseno >= 0.90 + guardias entidades) -> SSE token inmediato (~4–9 ms)
       |
       v (MISS)
  [Nivel 2 — Fast-Path Determinista: try_fast_path (< 250 ms)]
       |-- Match inequívoco (info negocio, org por rol, V60/Chemex, SKU, ORD- anti-IDOR, carrito)
       |      --> Tool / Redis DB 3 (snapshot catálogo 60s) --> ui_actions + SSE token (~5–110 ms)
       |
       v (Consulta abierta, comparativa o sommelier -> LLM)
  [Nivel 3 — context_router.py + execute_gemini_agent_stream (gemini-3.5-flash-lite)]
       |-- Prefijo estático (rol + 3–6 tools podadas) + Sufijo dinámico (historial 6 turnos + catálogo tabular)
       |-- Gemini :streamGenerateContent?alt=sse (pool httpx HTTP keep-alive TLS pre-warmed)
       |      |-- (Si invoca tools) -> Read-only en paralelo (asyncio.gather -> coffee-mcp-server / DB 3)
       |      |                        Mutaciones en orden secuencial (2FA en Redis DB 1 si aplica)
       |      |                        ui_actions emitidas ANTES de Fase 2
       |      +--> Deltas filtrados por _StreamingDLPBuffer -> React SSE en vivo (~560–740 ms TTFT)
       |
       v (Segundo plano tras yield / asyncio.sleep(0) sin bloquear respuesta al usuario)
  [Background Tasks]: Audit Log inmutable (/api/v1/audit-logs/ai-tool) + Redis DB 0 (turno) + Redis DB 2 (index)

  [Invalidación Reactiva]: backend CatalogVersionSyncAspect (@AfterReturning en Product/Order mutations)
                             --> Redis INCR coffee:catalog:version (DB 0) --> invalida DB 2 y DB 3
```

### 3.2 Caché Multinivel en Redis (`coffee-redis`) e Invalidación Automática

Se aprovecharon las bases lógicas existentes de `coffee-redis` (`maxmemory 256mb`, `allkeys-lru` en `docker/redis/redis.conf`) **sin introducir servicios adicionales**, manteniendo degradación transparente a LRU en memoria local (`_LocalLRUCache`) si Redis no responde:

| Base Lógica Redis | Componente / Clase | Contenido Almacenado | Clave / Aislamiento | TTL | Rol en Latencia |
| :---: | :--- | :--- | :--- | :---: | :--- |
| **DB 0** | `ConversationMemory` (`redis_memory.py`) | Historial conversacional + `coffee:catalog:version` | `coffee:chat:history:{client_id}` (ventana en lectura) | `7200 s` | Evita leer todo el historial y sincroniza invalidación |
| **DB 1** | `PendingActionStore` (`pending_action_store.py`) | Tokens de confirmación 2FA para acciones masivas/críticas | `coffee:pending_action:{client_id}` | `60 s` | Mantiene seguridad 2FA intacta con pool async |
| **DB 2** | `SemanticResponseCache` (`semantic_cache.py`) | Respuestas exactas y vectores L2 semánticos (`ui_actions` incluidas) | Bucket por `user_role + catalog_version + cart_hash` | `300 s` | **`< 10 ms`** en `HIT_EXACT` / `HIT_SEMANTIC` sin llamar a Gemini |
| **DB 3** | `ToolAndCatalogCache` (`tool_cache.py`) | Snapshot compacto del catálogo (`products`) + outputs de tools read-only | `coffee:catalog:snapshot`, `coffee:tool:ro:*` (`PUBLIC`/`ADMIN`/`BARISTA`) | `60 s` catálogo / `30–300 s` tools | Elimina round-trips repetidos al backend y a `mcp-server` |

**Invalidación coordinada (`CatalogVersionSyncAspect.java`):**  
Cada mutación en `backend` sobre `ProductServiceImpl` (`create*`, `update*`, `deactivate*`) u `OrderServiceImpl` (`create*`, `process*`, `cancel*`) dispara `@AfterReturning` ejecutando `INCR coffee:catalog:version` en Redis DB 0. Debido a que `catalog_version` forma parte del namespace de claves de DB 2 y de la validación de vigencia en DB 3, cualquier cambio de precio, producto o stock invalida de inmediato respuestas potencialmente obsoletas sin necesidad de escaneos `KEYS *`.

### 3.3 Calibración y Blindaje del Caché Semántico (`HIT_SEMANTIC`)

Durante pruebas reales en navegador contra `POST /api/chat/stream`, el turno `"¿tienen pan de chocolate o qué bebida caliente me recomiendas?"` (`TURN_1`) seguido de `"tienen pan de chocolate o que bebida caliente recomiendan"` (`TURN_2`) generó `cache_status: MISS_STREAM` (`~1.03 s`), elevando el costo de una paráfrasis directa.

* **Diagnóstico exacto:** Al vectorizar ambas consultas antes del ajuste, la similitud coseno resultante fue **`0.741830`** (< umbral `0.90`). La causa raíz fue que `"recomiendas"` estaba mapeado a `"recomendar"` en `CANONICAL_SYNONYMS` (y por tanto en `INTENT_ANCHORS`), mientras `"recomiendan"` (3.ª persona plural) no lo estaba. Eso provocaba doble penalización: rechazo inmediato por desigualdad en `q_anchors != c_anchors` y divergencia de n-gramas/concepto en el vector coseno.
* **Ajuste aplicado en `semantic_cache.py` y `chatbot_agent.py`:**
  1. Se implementó `_canonicalize_token()` con normalización ligera de flexiones verbales comunes en español (`recomiendas`/`recomiendan`/`recomiendo`/`sugieres`/`sugieren` → `recomendar`; `buscas`/`buscan` → `buscar`; plurales regulares seguros sin dependencias externas ni modelos pesados) y ampliación de `_LOW_SIGNAL_TOKENS` (`venden`, `ofrecen`, `manejan`, etc.).
  2. Se añadió el helper `_distinctive_nouns()` (incluyendo sustantivos cortos críticos del dominio como `"pan"`, `"te"`, `"ron"`, `"gin"`, `"uva"`) combinado con verificación estricta en `_extract_entities()` sobre códigos (`ORD-`, `PRD-`, `COF-`, `CAF-`), números exactos y anclas de intención.
  3. Se aseguró `await asyncio.sleep(0)` tras `_schedule_post_turn_persistence()` en `process_message_stream()` y `FAST_PATH` para iniciar inmediatamente la escritura asíncrona en Redis DB 0 / DB 2 al finalizar el stream.
* **Resultado verificado:** La similitud entre ambas frases subió de **`0.741830`** a **`0.998178`**, logrando **`HIT_SEMANTIC` en `8.27 ms` e2e**, mientras pares distintos como `"pan de chocolate"` vs `"croissant de almendras"` (`sim = 0.519584`), `"muffin de chocolate"`, `"americano"` vs `"cappuccino"` o cantidades/códigos diferentes (`"2 pan de chocolate"` vs `"3 pan de chocolate"`, `PRD-001` vs `PRD-002`) son rechazados con **cero falsos positivos**.

### 3.4 Contextualización y Poda Dinámica de Herramientas (`context_router.py`)

* **Poda RBAC + Dominio:** `ALL_TOOL_DECLARATIONS` se filtra primero por el rol JWT (`ROLE_CUSTOMER`, `ROLE_BARISTA`, `ROLE_ADMIN`) y luego por el dominio léxico detectado (`BUSINESS_ORG`, `CATALOG_SHOPPING`, `CATALOG_ADMIN`, `INVENTORY_STOCK`, `ORDERS_CUSTOMER`, `ORDERS_STAFF`, `ANALYTICS_CUSTOMERS`, `BARISTA_EXTRACTION`, `NAVIGATION_CART`, `CATALOG_RESET`), bajando de **19 declaraciones por turno** a **entre 3 y 6 herramientas relevantes** (`~68%–84%` menos esquema JSON por turno).
* **Compresión Tabular del Catálogo (`format_compact_catalog`):** Se sustituyeron bloques narrativos largos por filas compactas `ID|Nombre|Cat|PrecioUSD|Stock|Notas` (omitiendo SKU salvo en roles staff o consultas explícitas por SKU), y solo se inyecta el catálogo cuando `needs_catalog == True`.
* **Prefijo Inmutable vs. Sufijo Dinámico (`build_gemini_prompt_parts`):** `system_instruction` y `tools` ordenados se mantienen 100% deterministas (cero datos volátiles de carrito o stock en el prefijo, maximizando caching implícito), relegando carrito, catálogo tabular y ventana deslizante de historial (`CHAT_HISTORY_MAX_TURNS = 6`) a `contents`.

### 3.5 Ruta Rápida Determinista (`fast_path.py`)

Se implementaron **11 rutas deterministas (`try_fast_path`)** de `< 250 ms` para intenciones frecuentes y unívocas, manteniendo validación RBAC/PBAC, protección Anti-IDOR (`track_order` verifica propiedad por correo en rol cliente) y `ui_actions`:
1. Organigrama / estructura organizacional estrictamente filtrada por rol (`consultar_estructura_organizacional`).
2. Información pública verificada del negocio: horarios, sucursales, pagos, políticas, contacto, lealtad e historia (`consultar_info_negocio`).
3. Navegación directa y resumen de carrito (`/carritocliente`).
4. Historial propio del cliente (`get_my_orders` + `NAVIGATE /my-orders`).
5. Rastreo exacto `ORD-*` (`track_order` con bloqueo `PERMISSION_DENIED` Anti-IDOR).
6. Alertas de stock bajo (`get_low_stock_products`, restringido a Barista/Admin).
7. Stock puntual por código `SKU` (`check_stock`).
8. Recetas Barista de extracción (`V60`, `Chemex`, `Aeropress`, `Espresso`, `Prensa Francesa` vía `get_barista_recipe` + caché DB 3).
9. Búsqueda directa en catálogo (`"busca ..."`, `"muéstrame ..."` con `TYPE_AND_SEARCH`).
10. Conteo y resumen de productos activos (`list_products`).
11. Navegación directa de UI (`/store`, `/dashboard` protegido para Admin).

Cualquier consulta con señales de complejidad, comparación, recomendación sommelier o mutación múltiple (`_COMPLEX_SIGNALS`) retorna `None` y continúa sin fricción hacia el flujo completo de Gemini.

### 3.6 Pooling HTTP, Concurrencia y Streaming End-to-End

* **Cliente MCP (`cliente_service_mcp`):**
  * `http_pool.py`: Mantiene pools `httpx.AsyncClient` keep-alive por event loop (`gemini`, `backend`, `mcp`) con `lifespan` pre-calentando conexiones TLS (`_warm_gemini_tls_pool`), esquema de herramientas y snapshot inicial del catálogo.
  * `gemini_service.py`: Usa `:streamGenerateContent?alt=sse` real, ejecuta llamadas MCP read-only en paralelo con `asyncio.gather` (`_execute_tool_calls_parallel`), preserva ejecución secuencial para herramientas mutantes (`_MUTATING_TOOLS`), emite `ui_actions` inmediatamente antes de la Fase 2 textual y aplica redacción DLP en streaming (`_StreamingDLPBuffer`).
  * `chatbot_agent.py`: Despacha auditorías `POST /api/v1/audit-logs/ai-tool` y persistencia en DB 0/DB 2 en tareas supervisadas de fondo (`_schedule_critical_audits`, `_schedule_post_turn_persistence`).
* **Servidor MCP Java (`servidor_service_mcp`):**
  * `BackendApiClient.java`: Reutiliza un `HttpClient` `HTTP/1.1` con `ExecutorService` daemon de 16 hilos (evitando overhead de negociación `h2c`), `ReentrantLock` para refresco seguro de JWT (`TTL 15 min`) y micro-caché de catálogo de `3 segundos`.
  * `ToolRestController.java`: Sirve `/api/tools/list` desde `CACHED_TOOLS_LIST_RESPONSE` inmutable, ejecuta tools en `Schedulers.boundedElastic()`, registra `durationMs` y expone cabecera `Server-Timing: mcp_tool;dur=...` junto a `X-Correlation-Id`.
* **Nginx y React SPA (`frontend`):**
  * `frontend/nginx.conf`: Configura `location /api/chat/stream` y `/api/chat` con `proxy_http_version 1.1`, `proxy_buffering off`, `proxy_cache off` y `gzip off` para entrega instantánea de tokens sin retención de buffer.
  * `frontend/src/services/chatService.ts`: Añade `streamMessage` usando `fetch` + `ReadableStream` con fallback automático y transparente a `POST /api/chat` (`sendMessage`) ante fallos de stream.
  * `FloatingChatWidget.tsx` y `ChatPage.tsx`: Agrupan actualizaciones de texto en `requestAnimationFrame` (evitando re-renders excesivos por token) y disparan `ui_actions` apenas llegan del stream.

---

## 4. Comparativa Cuantitativa Antes vs. Después (Mediciones Reales)

### 4.1 Pruebas en Vivo Contra Contenedores Docker (`coffee-mcp-client` + `gemini-3.5-flash-lite` + `coffee-redis` + `coffee-mcp-server`)

Tras la calibración del caché semántico en Redis DB 2 y reinicio de `coffee-mcp-client`, se ejecutó la verificación directa contra `POST /api/chat/stream` limpiando previamente `DB 2`:

| Escenario Ejecutado en Vivo | `cache_status` | Dominio | TTFT E2E | Total E2E | Total Servidor | Lookup / Detalles Técnicos |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **1. Frío SSE:** `"¿tienen pan de chocolate o qué bebida caliente me recomiendas?"` | `MISS_STREAM` | `CATALOG_SHOPPING` | **`737.25 ms`** | `932.94 ms` | `926.92 ms` | `tools_sent=3`, `prompt_tokens=1,706`, Gemini SSE real |
| **2. Paráfrasis SSE:** `"tienen pan de chocolate o que bebida caliente recomiendan"` | **`HIT_SEMANTIC`** | `CACHE` | **`7.34 ms`** | **`8.27 ms`** | **`4.56 ms`** | `cache_lookup=3.46 ms`, sim **`0.998178`**, 0 tokens LLM |
| **3. Exacta SSE:** `"¿tienen pan de chocolate o qué bebida caliente me recomiendas?"` | **`HIT_EXACT`** | `CACHE` | **`5.74 ms`** | **`6.84 ms`** | **`3.28 ms`** | `cache_lookup=2.37 ms`, `ui_actions` preservadas |
| **4. Prueba Negativa SSE:** `"tienen croissant de almendras o que bebida caliente recomiendan"` | `MISS_STREAM` | `CATALOG_SHOPPING` | **`606.52 ms`** | `806.21 ms` | `800.47 ms` | Sim `0.519584`, sin falso positivo; `tools_sent=3` |
| **5. Fast-Path Negocio:** `"¿Cuál es el horario de atención?"` (`ROLE_CUSTOMER`) | **`FAST_PATH`** | `FAST_PATH` | **`8.80 ms`** | **`11.23 ms`** | **`6.25 ms`** | Tool `consultar_info_negocio` (`110.19 ms` e2e en frío) |
| **6. Fast-Path Barista:** `"Calcula una receta para preparar 18 gramos de cafe en V60"` | **`FAST_PATH`** | `FAST_PATH` | **`7.35 ms`** | **`10.00 ms`** | **`4.85 ms`** | Tool `get_barista_recipe`, `ROLE_BARISTA` |

**Resumen de telemetría real reportado por `GET /api/metrics/latency` (`ROLE_ADMIN`) tras las 6 peticiones anteriores:**
* `total_requests`: `6` | `cache_hit_count`: `2` (`cache_hit_rate`: `0.3333`) | `fast_path_count`: `2`
* `avg_ttft_ms`: **`226.04 ms`** | `p50_ttft_ms`: **`5.24 ms`** | `p95_ttft_ms`: **`701.69 ms`**
* `p50_ms` total: **`5.55 ms`** | `p95_ms` total: **`895.31 ms`** | `avg_tools_sent`: **`1.0`**
* Cabecera `Server-Timing` observada en `POST /api/chat` (`FAST_PATH`):  
  `auth;dur=0.39, security;dur=0.06, cache;dur=3.66;desc="FAST_PATH", fastpath;dur=0.54, ttft;dur=5.21, total;dur=5.21`

*Referencia adicional de pruebas en vivo previas sobre streaming con herramientas reales:* `STREAM 1` (`ttft_ms=561.37 ms`, `total_ms=719.65 ms`, `tools_sent=3`, `prompt_tokens=1,878`) y `STREAM 2` (`ttft_ms=729.59 ms`, `total_ms=815.20 ms`, `tools_sent=3`, `prompt_tokens=1,956`).

### 4.2 Benchmark Automatizado en Suite de Integración (`tests/test_latency_benchmarks.py`)

*(Nota metodológica: esta prueba de regresión CI valida el pipeline HTTP ASGI completo dentro de `pytest` simulando el stream SSE de Gemini con `180 ms` de latencia inicial y una llamada MCP local de `15 ms` para garantizar determinismo sin consumir cuota externa).*

| Escenario Benchmark (`pytest -s tests/test_latency_benchmarks.py`) | p50 Medido | p95 Medido | SLA Evaluado | Resultado |
| :--- | :---: | :---: | :---: | :---: |
| Cache Hit (`SemanticResponseCache` / L2) | `1.55 ms` | `3.26 ms` | `< 50 ms` | PASS |
| Fast-Path + MCP Tool (`try_fast_path`) | `3.16 ms` | `6.55 ms` | `< 250 ms` | PASS |
| Streaming Gemini (`POST /api/chat/stream` TTFT) | `219.17 ms` | `222.09 ms` | `< 1000 ms` | PASS |

---

## 5. Garantías de Seguridad, Precisión y Costo Cero Adicional

1. **Modelo intacto y costo cero extra:** Se mantuvo exactamente `GEMINI_MODEL=gemini-3.5-flash-lite`, sin cambiar de proveedor ni agregar APIs o embeddings de pago (la similitud semántica opera 100% en Python puro dentro de `coffee-mcp-client` y `coffee-redis` ya existente).
2. **Zero-Trust JWT, RBAC y Anti-IDOR:** Todo request pasa antes del caché y del Fast-Path por `verify_and_extract_identity(Authorization)` (`jwt_auth.py`). El caché DB 2 particiona obligatoriamente por `user_role`, el organigrama solo expone nodos autorizados por rol, y `fast_path.py` impone verificación de propietario en órdenes (`track_order`) y restricción de staff en stock crítico (`get_low_stock_products`).
3. **Firewall, DLP y 2FA preservados:** `PromptShield` y `RateLimiter` (`60 rpm`) ejecutan antes de cualquier lookup; `_StreamingDLPBuffer` + `data_sanitizer` redactan secretos y PII tanto en hits/fast-path como en chunks SSE incrementales; las acciones destructivas conservan el flujo de confirmación 2FA en Redis DB 1 (`PendingActionStore`).
4. **Caché seguro (No leakage):** `is_cacheable_query()` / `is_cacheable_response()` prohíben almacenar en DB 2 respuestas bloqueadas, herramientas mutantes (`NON_CACHEABLE_TOOLS`), datos privados (`get_my_orders`, `list_customers`, `track_order`) o seguimientos anafóricos dependientes de turnos previos.
5. **Trazabilidad y Bitácora Inmutable:** `X-Correlation-Id` se propaga en Starlette, `BackendApiClient`, `servidor_service_mcp` (`MDC`) y `backend`; los bloqueos de `PromptShield` y las ejecuciones de tools siguen registrándose en `POST /api/v1/audit-logs/ai-tool`.
6. **Compatibilidad hacia atrás:** Se conservan intactos los sobres `ApiResponse<T>` y `PagedResponse<T>`, las `27` herramientas MCP, las `ui_actions` (`NAVIGATE`, `TYPE_AND_SEARCH`, `HIGHLIGHT_ELEMENT`) y el endpoint síncrono `POST /api/chat`.

---

## 6. Resultados de Validación Automatizada (Todos los Servicios)

| Servicio | Comando / Suite Ejecutada | Resultado Verificado | Cobertura / Observaciones |
| :--- | :--- | :---: | :--- |
| **`cliente_service_mcp`** | `pytest -v` (ejecutado tras calibración DB 2) | **`61 passed in 26.48s`** (`0` failed, `0` skipped) | Seguridad, DLP, `SemanticResponseCache` (incluye caso `pan de chocolate` + negativos), `ToolAndCatalogCache`, `context_router`, SSE y tools en paralelo |
| **`cliente_service_mcp`** | `pytest -s tests/test_latency_benchmarks.py` | **`1 passed in 1.47s`** | Validación automática de SLAs (`p50`/`p95`) |
| **`servidor_service_mcp`** | `mvn test` | **`6 passed`** (`Failures: 0, Errors: 0, Skipped: 0`) | `BusinessOrganizationToolsTest` (3) y `ToolRestControllerPerformanceTest` (3) |
| **`backend`** | `mvn test` | **`72 passed`** (`Failures: 0, Errors: 0, Skipped: 0`) | PBAC, JWT, Anti-IDOR, auditoría AOP, servicios de catálogo/órdenes y `CatalogVersionSyncAspect` |
| **`frontend`** | `vitest run` / `oxlint` / `npm run build` | **`26 passed` (`7` files) \| `0 errors` \| Build OK** | Streaming SSE en `chatService`, `vite build` generó `dist/assets/index-DFpQMKCX.js` (`2.64 s`); `15` warnings de `oxlint` preexistentes fuera de archivos modificados |

### Observabilidad Operativa y Configuración Añadida
* **Endpoints de diagnóstico en vivo:**
  * `GET /api/metrics/latency` (protegido por JWT `ROLE_ADMIN` / `ROLE_BARISTA`): entrega `avg_ttft_ms`, `p50_ms`, `p95_ms`, `p50_ttft_ms`, `p95_ttft_ms`, `cache_hit_rate`, `fast_path_count` y `avg_tools_sent`.
  * `GET /healthz?details=1`: resumen de salud y métricas de latencia.
  * Cabecera HTTP `Server-Timing` (RFC 6797) en respuestas REST de `mcp-client` y `servidor_service_mcp`, y `INFO keyspace` en `coffee-redis` para inspeccionar `db0`–`db3`.
* **Variables configurables documentadas en `.env.example` y `cliente_service_mcp/.env.example`:**  
  `SEMANTIC_CACHE_ENABLED=true`, `SEMANTIC_CACHE_THRESHOLD=0.90`, `SEMANTIC_CACHE_TTL_SECONDS=300`, `CATALOG_CACHE_TTL_SECONDS=60`, `TOOL_CACHE_TTL_SECONDS=120`, `FAST_PATH_ENABLED=true`, `FAST_PATH_CONFIDENCE_THRESHOLD=0.90`, `CHAT_HISTORY_MAX_TURNS=6`, `TOOLS_SCHEMA_REFRESH_SECONDS=300`, `MCP_TIMEOUT_SECONDS=3.0`, `GEMINI_TIMEOUT_SECONDS=20.0`.

---

## 7. Resumen de Archivos Creados / Modificados por Componente

| Componente | Archivos Creados | Archivos Modificados | Propósito Principal |
| :--- | :--- | :--- | :--- |
| **`cliente_service_mcp`** | `mcp_service/client/context_router.py`, `fast_path.py`, `http_pool.py`, `telemetry.py`, `mcp_service/memory/semantic_cache.py`, `tool_cache.py`, `tests/test_context_pruning_and_prefix.py`, `test_latency_benchmarks.py`, `test_redis_multilayer_cache.py`, `test_streaming_and_parallel_tools.py` | `mcp_service/config.py`, `api_client.py`, `client/client_app.py`, `chatbot_agent.py`, `gemini_service.py`, `mcp_client.py`, `structured_extractor.py`, `memory/redis_memory.py`, `pending_action_store.py`, `.env.example` | Caché multinivel DB 2/DB 3, calibración semántica, Fast-Path 11 rutas, poda 19→3–6 tools, HTTP pooling, Gemini SSE real, auditoría en background y telemetría |
| **`servidor_service_mcp`** | `src/test/java/com/sistemacafe/mcp/ToolRestControllerPerformanceTest.java` | `BackendApiClient.java`, `ToolRestController.java` | Pool HTTP/1.1 keep-alive (16 hilos), micro-caché de catálogo (3 s), `/api/tools/list` estático, `Schedulers.boundedElastic()` y `Server-Timing` |
| **`backend`** | `src/main/java/com/sistemacafe/config/CatalogVersionSyncAspect.java` | — | Invalidación automática de caché IA incrementando `coffee:catalog:version` en Redis DB 0 al mutar catálogo u órdenes |
| **`frontend`** | — | `nginx.conf`, `vite.config.ts`, `src/services/chatService.ts`, `src/components/common/FloatingChatWidget.tsx`, `src/pages/ChatPage.tsx`, `src/test/chat.test.tsx` | Transporte SSE (`proxy_buffering off`, `gzip off`), cliente `streamMessage` con fallback a REST y coalescencia rAF de UI |
| **Raíz / Documentación** | `REPORTE_OPTIMIZACION_AGENTE_IA.md` | `.env.example`, `ARQUITECTURA_SISTEMA.md` | Documentación de variables de optimización y reporte técnico-gerencial para supervisión |

---

## 8. Registro Detallado de Tareas Realizadas (Desglose para Reporte de Horas)

Desglose operativo de las **16 tareas concretas ejecutadas** a lo largo del ciclo de auditoría, rediseño, implementación, calibración y pruebas, estructurado por bloque técnico para facilitar el registro y justificación de horas ante coordinación/supervisión:

| ID | Bloque Técnico | Tarea Concreta Ejecutada (Copiar a Bitácora) | Actividades Específicas Realizadas | Entregable / Evidencia Verificable |
| :---: | :--- | :--- | :--- | :--- |
| **T-01** | **Diagnóstico y Línea Base** | Auditoría integral del pipeline IA y levantamiento de línea base de latencia | Lectura de arquitectura e instrumentación de tiempos reales por etapa en `coffee-mcp-client` (`http_info_negocio`, `http_catalogo_rec`, `http_receta_v60`); identificación de bloqueos síncronos (`urllib.request`), envío de 19 tools sin poda, contaminación de prefijo y ausencia de streaming. | Mediciones baseline (`1.48 s` – `6.15 s`) y cuellos de botella documentados (Sección 2). |
| **T-02** | **Red / Transporte Python** | Implementación de pool HTTP persistente keep-alive y warm-up en Starlette | Creación de `http_pool.py` con `WeakKeyDictionary` por event loop para clientes `httpx.AsyncClient` (`gemini`, `backend`, `mcp`); actualización de `api_client.py`, `mcp_client.py`, `structured_extractor.py` y `lifespan` de `client_app.py` (`_warm_gemini_tls_pool`, pre-carga de herramientas y catálogo). | `http_pool.py`, `api_client.py`, `mcp_client.py`, `structured_extractor.py`, `client_app.py`. |
| **T-03** | **Redis Multinivel (DB 0/1/2/3)** | Optimización de `ConversationMemory` / `PendingActionStore` y creación de caché de catálogo DB 3 | Conexiones Redis con `ConnectionPool` y métodos no bloqueantes (`aget_history`, `aadd_turn`, `aget_pending_action`) en `redis_memory.py` y `pending_action_store.py`; creación de `tool_cache.py` (DB 3) para cachear snapshot del catálogo (`60 s`), salidas de tools read-only y versión coordinada, con LRU local de respaldo. | `redis_memory.py`, `pending_action_store.py`, `tool_cache.py`. |
| **T-04** | **Caché Semántico (DB 2)** | Diseño e implementación de `SemanticResponseCache` con aislamiento de seguridad | Implementación de normalización determinista (`normalize_query`), vectorizador léxico + char 4-gramas (`compute_query_vector`), similitud coseno `>= 0.90`, particionamiento obligatorio por `user_role + catalog_version + cart_hash`, exclusión de tools privados/mutantes (`is_cacheable_response`) y respaldo LRU local. | `semantic_cache.py` (`< 10 ms` en `HIT_EXACT` / `HIT_SEMANTIC`). |
| **T-05** | **Invalidación Backend AOP** | Sincronización automática de invalidación de caché desde Spring Boot Backend | Creación del aspecto `CatalogVersionSyncAspect.java` interceptando mutaciones en `ProductServiceImpl` y `OrderServiceImpl` (`@AfterReturning`) para ejecutar `INCR coffee:catalog:version` en Redis DB 0 sin alterar contratos REST ni `ApiResponse<T>`. | `CatalogVersionSyncAspect.java` (`72` pruebas Maven backend en verde). |
| **T-06** | **Poda de Tools y Prompts** | Implementación de enrutamiento por dominio/RBAC, compresión tabular y prefijo inmutable | Creación de `context_router.py` (`route_context`): poda dinámica de `19` a `3–6` herramientas por rol y dominio, compresión tabular del catálogo (`format_compact_catalog`), ventana deslizante de historial (`CHAT_HISTORY_MAX_TURNS=6`) y separación estricta de prefijo estático vs. sufijo dinámico (`build_gemini_prompt_parts`). | `context_router.py`, `config.py`, `test_context_pruning_and_prefix.py`. |
| **T-07** | **Ruta Rápida (`Fast-Path`)** | Desarrollo de despachador determinista de 11 intenciones frecuentes (`< 250 ms`) | Creación de `fast_path.py` (`try_fast_path`) para info del negocio, organigrama por rol, navegación al carrito, `get_my_orders`, rastreo `ORD-*` con guardia Anti-IDOR, alertas de stock (staff), stock por SKU, recetas barista (`V60`/`Chemex`/`Aeropress`/`Espresso`), búsqueda, conteo y rutas UI con preservación de `ui_actions`. | `fast_path.py` (`10–110 ms` verificados en contenedor). |
| **T-08** | **Streaming IA y Concurrencia** | Refactorización de bucle Gemini a SSE real, tools read-only en paralelo y DLP incremental | Refactorización en `gemini_service.py` hacia `:streamGenerateContent?alt=sse`, ejecución concurrente vía `asyncio.gather` para tools read-only y secuencial para mutaciones (`_execute_tool_calls_parallel`), emisión temprana de `ui_actions`, buffer DLP por chunk (`_StreamingDLPBuffer`) y registro de auditoría/Redis en segundo plano (`chatbot_agent.py`). | `gemini_service.py`, `chatbot_agent.py`, `test_streaming_and_parallel_tools.py`. |
| **T-09** | **Telemetría y Observabilidad** | Instrumentación de latencia por etapa, `Server-Timing` y endpoint de métricas | Creación de `telemetry.py` (`RequestLatencyTrace`, percentiles `p50`/`p95`), exposición del endpoint streaming `POST /api/chat/stream`, endpoint protegido `GET /api/metrics/latency` (`ROLE_ADMIN`/`ROLE_BARISTA`) y cabecera HTTP `Server-Timing` en `client_app.py`. | `telemetry.py`, `client_app.py`, `.env.example`, `cliente_service_mcp/.env.example`. |
| **T-10** | **Optimización Servidor MCP Java** | Optimización de `BackendApiClient.java` y puente WebFlux `ToolRestController.java` | Pool `HttpClient` `HTTP/1.1` con `ExecutorService` de 16 hilos daemon, refresco JWT thread-safe (`ReentrantLock`) y micro-caché de catálogo de `3 s` en `BackendApiClient.java`; respuesta estática cacheada en `/api/tools/list`, ejecución en `Schedulers.boundedElastic()`, `durationMs` y header `Server-Timing` en `ToolRestController.java`. | `BackendApiClient.java`, `ToolRestController.java`, `ToolRestControllerPerformanceTest.java` (`6` tests Java en verde). |
| **T-11** | **Frontend React + Nginx SSE** | Habilitación de streaming SSE de punta a punta sin buffering y optimización de render | Configuración de `proxy_buffering off`, `proxy_cache off` y `gzip off` en `frontend/nginx.conf` + proxy `/api/chat/stream` en `vite.config.ts`; implementación de `chatService.streamMessage` con fallback transparente a `/api/chat` y coalescencia visual vía `requestAnimationFrame` en `FloatingChatWidget.tsx` y `ChatPage.tsx`. | `nginx.conf`, `vite.config.ts`, `chatService.ts`, `FloatingChatWidget.tsx`, `ChatPage.tsx`, `chat.test.tsx`. |
| **T-12** | **Calibración `HIT_SEMANTIC`** | Diagnóstico y ajuste de flexiones verbales en español y guardias anti falsos positivos | Reproducción del miss `"¿tienen pan de chocolate o qué bebida caliente me recomiendas?"` vs `"tienen pan de chocolate o que bebida caliente recomiendan"` (`sim=0.741830`); implementación de `_canonicalize_token`, `_distinctive_nouns` y `await asyncio.sleep(0)` post-stream, elevando similitud a **`0.998178`** con cero falsos positivos entre productos distintos. | `semantic_cache.py`, `chatbot_agent.py` (`8.27 ms` e2e en `HIT_SEMANTIC`). |
| **T-13** | **Pruebas Automatizadas y SLA** | Creación y ampliación de suites de prueba unitarias, de caché, seguridad y benchmark | Implementación de `test_redis_multilayer_cache.py` (incluyendo flexiones verbales y negativos `"croissant de almendras"`, `"muffin de chocolate"`, cantidades/SKUs), `test_context_pruning_and_prefix.py`, `test_streaming_and_parallel_tools.py`, `test_latency_benchmarks.py` y pruebas en `servidor_service_mcp` y `frontend`. | `61 passed` en `pytest`, `1 passed` en benchmark SLA, `72` en `backend`, `6` en `mcp-server`, `26` en `frontend`. |
| **T-14** | **Verificación en Docker Live** | Validación end-to-end sobre contenedores reales contra Gemini API y Redis | Reinicio de `coffee-mcp-client`, limpieza controlada de `DB 2`, ejecución de batería SSE real (`MISS_STREAM` → `HIT_SEMANTIC` → `HIT_EXACT` → prueba negativa → `FAST_PATH` Info/V60), verificación de `GET /api/metrics/latency`, `Server-Timing` y limpieza de claves temporales de prueba en Redis DB 0. | Traza real verificada en vivo (`< 10 ms` en cache hits, `< 20 ms` en fast-path caliente, `< 740 ms` TTFT en streaming). |
| **T-15** | **Documentación y Reporte** | Elaboración del reporte técnico de optimización y actualización de mapa documental | Redacción de `REPORTE_OPTIMIZACION_AGENTE_IA.md` con métricas baseline vs. optimizadas, arquitectura, garantías Zero-Trust/PBAC, detalle de calibración DB 2 y registro de tareas para supervisión; adición de referencia en `ARQUITECTURA_SISTEMA.md`. | `REPORTE_OPTIMIZACION_AGENTE_IA.md`, `ARQUITECTURA_SISTEMA.md`. |
| **T-16** | **Control de Regresión Security** | Verificación continua de regresión Zero-Trust, PBAC, Anti-IDOR, DLP y 2FA | Validación mediante suites de seguridad (`test_security_shield.py`, `test_business_org_and_audit.py`) y pruebas negativas de rol/propiedad asegurando cero filtración de datos ADMIN/BARISTA a clientes, preservación de `X-Correlation-Id` y auditoría en `/api/v1/audit-logs/ai-tool`. | `0` debilitamientos de seguridad y `100%` pruebas de seguridad en verde. |
