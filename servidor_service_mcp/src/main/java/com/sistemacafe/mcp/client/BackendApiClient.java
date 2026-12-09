package com.sistemacafe.mcp.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistemacafe.mcp.dto.CoffeeProductDto;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Cliente HTTP nativo optimizado para comunicar el Servidor MCP con el Backend REST de Spring Boot
 * (por defecto {@code http://backend:8080}).
 *
 * <p>Decisiones de arquitectura para defensa técnica:</p>
 * <ul>
 *   <li><b>Transporte HTTP/1.1 Keep-Alive ({@link HttpClient}):</b> en lugar de instanciar un
 *       {@code WebClient} por petición o negociar HTTP/2 cleartext ({@code h2c}), reutiliza un
 *       {@link HttpClient} singleton sobre un pool fijo de 16 hilos daemon ({@code mcp-backend-http-*}),
 *       evitando sobrecarga de upgrade {@code h2c} y bloqueando únicamente en hilos controlados por
 *       {@code Schedulers.boundedElastic()} desde el controlador o los ejecutores MCP.</li>
 *   <li><b>Autenticación JWT con doble verificación:</b> obtiene y cachea el {@code accessToken}
 *       vía {@code POST /api/v1/auth/login} usando {@link ReentrantLock} y TTL de 15 minutos,
 *       invalidándolo automáticamente ante respuestas HTTP 401.</li>
 *   <li><b>Trazabilidad distribuida:</b> propaga {@code X-Correlation-Id} en cada solicitud saliente
 *       leyendo {@code traceId} desde SLF4J {@link MDC} o generando un identificador de 16 caracteres
 *       cuando la invocación proviene de una sesión SSE sin contexto HTTP previo.</li>
 *   <li><b>Timeouts y resiliencia:</b> aplica {@code connectTimeout} de 3s, timeout por petición de 4s
 *       (3s en {@code checkHealth}), micro-caché inmutable de catálogo de 3s invalidada en mutaciones
 *       y respaldo local en memoria ({@code fallbackProducts}) ante caídas o timeouts del backend.</li>
 * </ul>
 */
@Slf4j
@Component
public class BackendApiClient {

    /** Nombre estándar de la cabecera HTTP para propagar el identificador de correlación entre microservicios. */
    private static final String CORRELATION_HEADER = "X-Correlation-Id";
    /** Clave en SLF4J MDC donde se almacena temporalmente el traceId de la operación en curso. */
    private static final String MDC_TRACE_KEY = "traceId";
    /** Tiempo de vida en caché del token JWT de servicio (15 minutos en milisegundos). */
    private static final long TOKEN_TTL_MS = 15 * 60 * 1000L;
    /** Ventana de validez de la micro-caché de catálogo (3 segundos) para absorber ráfagas paralelas de tools. */
    private static final long CATALOG_MICRO_CACHE_TTL_MS = 3_000L;

    /** Pool dedicado de 16 hilos daemon para las operaciones asíncronas internas de {@link HttpClient}. */
    private static final ExecutorService HTTP_EXECUTOR = Executors.newFixedThreadPool(
            16,
            new java.util.concurrent.ThreadFactory() {
                private final AtomicInteger seq = new AtomicInteger(1);

                /**
                 * Crea hilos daemon nombrados para facilitar el diagnóstico en thread dumps y logs.
                 *
                 * @param r tarea runnable asignada por el pool de HttpClient
                 * @return hilo daemon con nombre secuencial {@code mcp-backend-http-<n>}
                 */
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "mcp-backend-http-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            }
    );

    /** Instancia singleton de {@link HttpClient} configurada con HTTP/1.1 y connectTimeout de 3 segundos. */
    private final HttpClient httpClient;
    /** URL base normalizada (sin barra final) del backend REST de Sistema Café. */
    private final String baseUrl;
    /** Usuario de cuenta técnica inyectado para autenticación JWT contra el backend. */
    private final String authUsername;
    /** Contraseña de cuenta técnica inyectada para autenticación JWT contra el backend. */
    private final String authPassword;
    /** Mapper Jackson compartido para deserializar respuestas {@code ApiResponse<T>} y DTOs. */
    private final ObjectMapper objectMapper;
    /** Cerrojo explícito para serializar la renovación de JWT y evitar estampidas de logins concurrentes. */
    private final ReentrantLock tokenLock = new ReentrantLock();
    /** Token JWT vigente en memoria; {@code volatile} garantiza visibilidad inmediata entre hilos. */
    private volatile String cachedToken;
    /** Instante epoch en milisegundos en que expira la validez local del JWT cacheado. */
    private volatile long tokenExpiresAtMs;

    /** Instantánea inmutable de productos cacheada por 3 segundos para lecturas concurrentes de catálogo. */
    private volatile List<CoffeeProductDto> microCachedCatalog;
    /** Instante epoch en milisegundos hasta el cual la micro-caché de catálogo es válida. */
    private volatile long catalogCacheExpiresAtMs;

    /** Respaldo local en memoria usado cuando el backend no responde o falla la conectividad. */
    private final List<CoffeeProductDto> fallbackProducts = new ArrayList<>();

    /**
     * Inicializa el cliente HTTP hacia el backend REST de Sistema Café.
     *
     * @param baseUrl URL base del backend (por defecto {@code http://backend:8080})
     * @param authUsername usuario técnico para obtener JWT en {@code /api/v1/auth/login}
     * @param authPassword contraseña técnica para obtener JWT en {@code /api/v1/auth/login}
     * @param objectMapper instancia de {@link ObjectMapper} gestionada por Spring Boot
     */
    public BackendApiClient(
            @Value("${backend.base-url:http://backend:8080}") String baseUrl,
            @Value("${backend.auth.username:admin}") String authUsername,
            @Value("${backend.auth.password:admin123}") String authPassword,
            ObjectMapper objectMapper) {
        // Normaliza la URL eliminando la barra final para concatenar rutas relativas sin dobles slashes
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.authUsername = authUsername;
        this.authPassword = authPassword;
        this.objectMapper = objectMapper;
        // Fuerza HTTP/1.1 keep-alive con connectTimeout de 3s y ejecutor dedicado de hilos daemon
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .executor(HTTP_EXECUTOR)
                .build();
    }

    /**
     * Retorna la URL base configurada hacia el backend REST (utilizada en reportes de salud).
     *
     * @return URL base normalizada del backend
     */
    public String getBaseUrl() {
        return this.baseUrl;
    }

    /**
     * Extrae el nodo {@code data} del sobre estándar {@code ApiResponse<T>}; si el payload no usa
     * envoltura (o no contiene {@code success} y {@code data} válidos), retorna la raíz del JSON.
     *
     * @param body cuerpo JSON crudo recibido desde el backend
     * @return nodo JSON útil listo para mapear a DTOs o listas
     * @throws Exception si el cuerpo no es JSON válido
     */
    public JsonNode unwrapDataNode(String body) throws Exception {
        // Si no hay contenido, evita NullPointerException devolviendo un MissingNode de Jackson
        if (body == null || body.isBlank()) {
            return objectMapper.missingNode();
        }
        JsonNode root = objectMapper.readTree(body);
        // Desenvuelve el contrato estándar ApiResponse { success, message, data } del backend Spring Boot
        if (root != null && root.isObject() && root.has("success") && root.has("data") && !root.get("data").isNull()) {
            return root.get("data");
        }
        return root;
    }

    /**
     * Resuelve el identificador de traza para la petición saliente desde SLF4J {@link MDC}
     * o genera uno aleatorio de 16 caracteres hexadecimales si no existe contexto previo.
     *
     * @return identificador de correlación no vacío
     */
    private String resolveTraceId() {
        // Reutiliza el traceId propagado desde ToolRestController cuando viene por puente HTTP
        String mdcTrace = MDC.get(MDC_TRACE_KEY);
        if (mdcTrace != null && !mdcTrace.isBlank()) {
            return mdcTrace.trim();
        }
        // Genera un traceId corto de 16 caracteres para invocaciones directas vía SSE sin MDC previo
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * Construye un {@link HttpRequest.Builder} base con cabeceras estándar de JSON, timeout de 4s,
     * propagación de {@code X-Correlation-Id} y cabecera {@code Authorization: Bearer} opcional.
     *
     * @param path ruta relativa del endpoint en el backend (debe iniciar con {@code /})
     * @param token JWT de acceso vigente o {@code null} para endpoints públicos como login o api-docs
     * @return constructor de petición HTTP preconfigurado
     */
    private HttpRequest.Builder newRequestBuilder(String path, String token) {
        // Aplica Accept JSON, propagación de X-Correlation-Id y timeout de lectura/respuesta de 4 segundos
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .header("Accept", "application/json")
                .header(CORRELATION_HEADER, resolveTraceId())
                .timeout(Duration.ofSeconds(4));
        // Adjunta el token Bearer únicamente cuando la operación requiere autenticación JWT
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    /**
     * Obtiene un JWT válido de forma segura entre hilos usando patrón double-checked locking
     * sobre {@code tokenLock}, evitando múltiples llamadas simultáneas a {@code /api/v1/auth/login}.
     *
     * @return token JWT vigente o el último valor conocido si falla la renovación
     */
    private String ensureToken() {
        // Lectura rápida sin bloqueo (fast-path) aprovechando visibilidad volatile
        long now = System.currentTimeMillis();
        if (cachedToken != null && now < tokenExpiresAtMs) {
            return cachedToken;
        }
        tokenLock.lock();
        try {
            // Segunda verificación dentro de la sección crítica para evitar logins redundantes en ráfagas
            now = System.currentTimeMillis();
            if (cachedToken != null && now < tokenExpiresAtMs) {
                return cachedToken;
            }
            // Autenticación contra POST /api/v1/auth/login con las credenciales técnicas configuradas
            Map<String, String> credentials = Map.of("username", authUsername, "password", authPassword);
            String body = objectMapper.writeValueAsString(credentials);
            HttpRequest req = newRequestBuilder("/api/v1/auth/login", null)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                if (data.has("accessToken") && !data.get("accessToken").asText().isBlank()) {
                    // Almacena el token y fija su ventana local de expiración de 15 minutos
                    this.cachedToken = data.get("accessToken").asText();
                    this.tokenExpiresAtMs = now + TOKEN_TTL_MS;
                    return this.cachedToken;
                }
            }
        } catch (Exception e) {
            // Registra advertencia sin abortar el flujo para permitir respuestas degradadas en las tools
            log.warn("No se pudo obtener token de autenticación del backend: {}", e.getMessage());
        } finally {
            tokenLock.unlock();
        }
        return cachedToken;
    }

    /**
     * Invalida inmediatamente el JWT cacheado si el backend rechaza la petición con HTTP 401
     * (por ejemplo, por expiración anticipada, rotación de secreto o reinicio del backend).
     *
     * @param statusCode código de estado HTTP devuelto por el backend
     */
    private void resetTokenIfUnauthorized(int statusCode) {
        if (statusCode == 401) {
            this.cachedToken = null;
            this.tokenExpiresAtMs = 0L;
        }
    }

    /**
     * Invalida manualmente la micro-caché de catálogo de 3 segundos tras cualquier operación de escritura
     * (creación de producto, ajuste de stock o cambio de estado de orden).
     */
    public void invalidateCatalogMicroCache() {
        this.microCachedCatalog = null;
        this.catalogCacheExpiresAtMs = 0L;
    }

    /**
     * Obtiene todos los productos del catálogo desde {@code GET /api/v1/products?page=0&amp;size=100},
     * desenvolviendo {@code ApiResponse<PagedResponse>} y normalizando el precio.
     *
     * <p>Utiliza una micro-caché inmutable de 3 segundos para absorber ráfagas paralelas de tools MCP
     * y retorna {@code fallbackProducts} en memoria si ocurre un fallo o timeout de red.</p>
     *
     * @return lista mutable de productos del catálogo
     */
    public List<CoffeeProductDto> getAllProducts() {
        // Verifica si existe una instantánea vigente en la micro-caché de 3 segundos
        long now = System.currentTimeMillis();
        List<CoffeeProductDto> snapshot = this.microCachedCatalog;
        if (snapshot != null && now < this.catalogCacheExpiresAtMs) {
            return new ArrayList<>(snapshot);
        }
        try {
            // Obtiene JWT vigente y solicita la primera página amplia del catálogo
            String token = ensureToken();
            HttpRequest req = newRequestBuilder("/api/v1/products?page=0&size=100", token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                // Soporta tanto respuesta paginada (campo content) como arreglo directo
                JsonNode contentNode = data.has("content") ? data.get("content") : data;
                if (contentNode.isArray()) {
                    List<CoffeeProductDto> list = new ArrayList<>();
                    for (JsonNode item : contentNode) {
                        CoffeeProductDto p = objectMapper.treeToValue(item, CoffeeProductDto.class);
                        normalizePrice(p);
                        list.add(p);
                    }
                    // Guarda copia inmutable para lecturas concurrentes dentro de la ventana TTL
                    this.microCachedCatalog = List.copyOf(list);
                    this.catalogCacheExpiresAtMs = System.currentTimeMillis() + CATALOG_MICRO_CACHE_TTL_MS;
                    return list;
                }
            }
        } catch (Exception e) {
            log.warn("Fallo al consultar productos del backend (usando respaldo): {}", e.getMessage());
        }
        // Degradación controlada ante error de red/timeout o respuesta inesperada del backend
        return new ArrayList<>(fallbackProducts);
    }

    /**
     * Busca un producto específico por su código SKU en {@code GET /api/v1/products/sku/{sku}}.
     *
     * @param sku código SKU del producto (se normaliza a mayúsculas y se codifica en URL)
     * @return {@link Optional} con el producto encontrado en backend o en el respaldo local
     */
    public Optional<CoffeeProductDto> getProductBySku(String sku) {
        if (sku == null || sku.isBlank()) return Optional.empty();
        String cleanSku = sku.trim().toUpperCase();
        try {
            // Codifica el SKU para evitar caracteres reservados en el segmento de ruta URI
            String token = ensureToken();
            String encodedSku = URLEncoder.encode(cleanSku, StandardCharsets.UTF_8);
            HttpRequest req = newRequestBuilder("/api/v1/products/sku/" + encodedSku, token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                CoffeeProductDto p = objectMapper.treeToValue(data, CoffeeProductDto.class);
                normalizePrice(p);
                return Optional.of(p);
            }
        } catch (Exception e) {
            log.warn("No se encontró producto en backend por SKU {}: {}", cleanSku, e.getMessage());
        }

        // Si el backend no respondió o no tuvo el SKU, intenta resolver contra el respaldo local en memoria
        return fallbackProducts.stream()
                .filter(p -> cleanSku.equalsIgnoreCase(p.getSku()))
                .findFirst();
    }

    /**
     * Registra un nuevo producto de cafetería en {@code POST /api/v1/products}.
     *
     * <p>Invalida inmediatamente la micro-caché de catálogo y, si el backend falla o devuelve
     * código distinto de 200/201, persiste el producto en {@code fallbackProducts} con ID sintético.</p>
     *
     * @param dto datos del producto a registrar
     * @return DTO creado por el backend o registrado en respaldo local
     */
    public CoffeeProductDto createProduct(CoffeeProductDto dto) {
        // Invalida micro-caché antes de mutar para garantizar frescura en lecturas posteriores
        invalidateCatalogMicroCache();
        try {
            String token = ensureToken();
            // Asegura compatibilidad enviando tanto unitPrice como price hacia el backend
            BigDecimal finalPrice = dto.getPrice() != null
                    ? dto.getPrice()
                    : (dto.getUnitPrice() != null ? dto.getUnitPrice() : BigDecimal.valueOf(18.00));

            Map<String, Object> reqBody = new LinkedHashMap<>();
            reqBody.put("sku", dto.getSku());
            reqBody.put("name", dto.getName());
            reqBody.put("description", dto.getDescription() != null ? dto.getDescription() : "Producto de cafetería: " + dto.getName());
            reqBody.put("imageUrl", dto.getImageUrl());
            reqBody.put("unitPrice", finalPrice);
            reqBody.put("price", finalPrice);
            reqBody.put("stockQuantity", dto.getStockQuantity() != null ? dto.getStockQuantity() : 30);
            reqBody.put("category", dto.getCategory() != null ? dto.getCategory() : "BEBIDAS_CALIENTES");
            reqBody.put("active", true);

            String body = objectMapper.writeValueAsString(reqBody);
            HttpRequest req = newRequestBuilder("/api/v1/products", token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if ((resp.statusCode() == 200 || resp.statusCode() == 201) && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                CoffeeProductDto created = objectMapper.treeToValue(data, CoffeeProductDto.class);
                normalizePrice(created);
                return created;
            }
            log.warn("Backend retornó HTTP {} al crear producto: {}", resp.statusCode(), resp.body());
        } catch (Exception e) {
            log.warn("Error creando producto en backend (registrando en respaldo local): {}", e.getMessage());
        }

        // Respaldo en memoria para mantener continuidad operativa durante contingencias del backend
        long nextId = fallbackProducts.size() + 10L;
        dto.setId(nextId);
        normalizePrice(dto);
        fallbackProducts.add(dto);
        return dto;
    }

    /**
     * Ajusta el inventario de un producto vía {@code PATCH /api/v1/products/{id}/stock}
     * alineado con el contrato {@code ProductStockUpdateDto} del backend ({@code quantity} y {@code operation}).
     *
     * @param productId identificador numérico del producto en el backend
     * @param quantity cantidad de unidades a sumar o descontar
     * @param movementType tipo de movimiento ({@code EGRESO}/{@code REDUCE} reduce; cualquier otro suma vía {@code ADD})
     * @return {@code true} si el backend confirmó HTTP 200; {@code false} ante error HTTP o excepción
     */
    public boolean updateStock(Long productId, int quantity, String movementType) {
        // Invalida micro-caché de catálogo para que futuras lecturas reflejen el nuevo stock
        invalidateCatalogMicroCache();
        try {
            String token = ensureToken();
            // Traduce la semántica de dominio MCP (INGRESO/EGRESO/AJUSTE) al enum del backend (ADD/REDUCE)
            String normalizedType = movementType != null ? movementType.trim().toUpperCase(Locale.ROOT) : "ADD";
            String operation = ("EGRESO".equals(normalizedType) || "REDUCE".equals(normalizedType)) ? "REDUCE" : "ADD";

            // El backend exige cantidad positiva >= 1 acompañada de la operación explícita
            Map<String, Object> bodyMap = Map.of(
                    "quantity", Math.max(1, Math.abs(quantity)),
                    "operation", operation
            );
            String body = objectMapper.writeValueAsString(bodyMap);
            HttpRequest req = newRequestBuilder("/api/v1/products/" + productId + "/stock", token)
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            log.warn("Error ajustando stock en backend: {}", e.getMessage());
        }
        return false;
    }

    /**
     * Consulta productos con existencias iguales o menores al umbral indicado mediante
     * {@code GET /api/v1/products/low-stock?threshold={threshold}}.
     *
     * @param threshold límite máximo de stock considerado crítico
     * @return lista de productos críticos desde el backend o filtrada desde {@code fallbackProducts}
     */
    public List<CoffeeProductDto> getLowStockProducts(int threshold) {
        try {
            String token = ensureToken();
            HttpRequest req = newRequestBuilder("/api/v1/products/low-stock?threshold=" + threshold, token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                JsonNode items = data.has("content") ? data.get("content") : data;
                if (items.isArray()) {
                    List<CoffeeProductDto> list = objectMapper.convertValue(items, new TypeReference<>() {});
                    if (list != null) {
                        list.forEach(this::normalizePrice);
                        return list;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Error consultando stock crítico en backend: {}", e.getMessage());
        }

        // Respaldo local filtrando productos almacenados en memoria bajo el umbral solicitado
        return fallbackProducts.stream()
                .filter(p -> p.getStockQuantity() != null && p.getStockQuantity() <= threshold)
                .toList();
    }

    /**
     * Consulta una orden por su código legible en {@code GET /api/v1/orders/number/{orderNumber}}.
     *
     * @param orderNumber código de orden (ejemplo {@code ORD-2026-0001})
     * @return {@link Optional} con el mapa de campos de la orden, o vacío si no existe o falla la red
     */
    public Optional<Map<String, Object>> getOrderByNumber(String orderNumber) {
        if (orderNumber == null || orderNumber.isBlank()) return Optional.empty();
        String cleanNum = orderNumber.trim().toUpperCase();
        try {
            String token = ensureToken();
            String encoded = URLEncoder.encode(cleanNum, StandardCharsets.UTF_8);
            HttpRequest req = newRequestBuilder("/api/v1/orders/number/" + encoded, token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                if (data.isObject()) {
                    Map<String, Object> map = objectMapper.convertValue(data, new TypeReference<>() {});
                    return Optional.of(map);
                }
            }
        } catch (Exception e) {
            log.warn("Orden {} no encontrada en backend: {}", cleanNum, e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * Lista hasta 20 órdenes recientes desde {@code GET /api/v1/orders?page=0&amp;size=20},
     * aplicando filtro opcional por estado operativo.
     *
     * @param status estado opcional ({@code PENDING}, {@code PREPARING}, {@code READY}, {@code DELIVERED}, {@code CANCELLED})
     * @return lista de órdenes en formato clave-valor o lista vacía ante error
     */
    public List<Map<String, Object>> getAllOrders(String status) {
        try {
            String token = ensureToken();
            // Agrega filtro de estado codificado solo cuando el solicitante especifica un valor no vacío
            String uri = "/api/v1/orders?page=0&size=20"
                    + (status != null && !status.isBlank() ? "&status=" + URLEncoder.encode(status.toUpperCase(), StandardCharsets.UTF_8) : "");
            HttpRequest req = newRequestBuilder(uri, token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                JsonNode content = data.has("content") ? data.get("content") : data;
                if (content.isArray()) {
                    return objectMapper.convertValue(content, new TypeReference<>() {});
                }
            }
        } catch (Exception e) {
            log.warn("Error listando órdenes en backend: {}", e.getMessage());
        }
        return Collections.emptyList();
    }

    /**
     * Actualiza el estado de una orden mediante {@code PATCH /api/v1/orders/{orderId}/status}.
     *
     * <p>Invalida la micro-caché de catálogo porque transiciones como cancelación o entrega
     * pueden afectar existencias reservadas o métricas relacionadas.</p>
     *
     * @param orderId identificador numérico de la orden en el backend
     * @param newStatus nuevo estado normalizado a mayúsculas
     * @return {@code true} si el backend respondió HTTP 200; {@code false} en caso contrario
     */
    public boolean updateOrderStatus(Long orderId, String newStatus) {
        invalidateCatalogMicroCache();
        try {
            String token = ensureToken();
            Map<String, String> bodyMap = Map.of("status", newStatus.toUpperCase());
            String body = objectMapper.writeValueAsString(bodyMap);
            HttpRequest req = newRequestBuilder("/api/v1/orders/" + orderId + "/status", token)
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            log.warn("Error actualizando estado de orden: {}", e.getMessage());
        }
        return false;
    }

    /**
     * Consulta el perfil de un cliente por correo electrónico en {@code GET /api/v1/customers/email/{email}}.
     *
     * @param email correo del cliente (normalizado a minúsculas y codificado en URL)
     * @return {@link Optional} con el mapa de datos del cliente o vacío si no existe/falla
     */
    public Optional<Map<String, Object>> getCustomerByEmail(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        String cleanEmail = email.trim().toLowerCase();
        try {
            String token = ensureToken();
            String encoded = URLEncoder.encode(cleanEmail, StandardCharsets.UTF_8);
            HttpRequest req = newRequestBuilder("/api/v1/customers/email/" + encoded, token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                if (data.isObject()) {
                    Map<String, Object> map = objectMapper.convertValue(data, new TypeReference<>() {});
                    return Optional.of(map);
                }
            }
        } catch (Exception e) {
            log.warn("Cliente con email {} no encontrado en backend: {}", cleanEmail, e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * Lista los baristas registrados desde {@code GET /api/v1/users/baristas}.
     * Requiere que el JWT de la cuenta técnica posea el permiso operativo {@code STAFF_BARISTA_MANAGE}.
     *
     * @return lista de usuarios con rol barista o lista vacía si falla o carece de permisos
     */
    public List<Map<String, Object>> getBaristas() {
        try {
            String token = ensureToken();
            HttpRequest req = newRequestBuilder("/api/v1/users/baristas", token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                if (data.isArray()) {
                    return objectMapper.convertValue(data, new TypeReference<>() {});
                }
            }
        } catch (Exception e) {
            log.warn("No se pudo consultar listado de baristas en backend: {}", e.getMessage());
        }
        return Collections.emptyList();
    }

    /**
     * Consulta las métricas consolidadas del tablero operativo en {@code GET /api/v1/dashboard/metrics}.
     *
     * @return mapa de métricas del backend o mapa vacío ante fallo de conexión/autenticación
     */
    public Map<String, Object> getDashboardMetrics() {
        try {
            String token = ensureToken();
            HttpRequest req = newRequestBuilder("/api/v1/dashboard/metrics", token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                if (data.isObject()) {
                    return objectMapper.convertValue(data, new TypeReference<>() {});
                }
            }
        } catch (Exception e) {
            log.warn("Error consultando métricas de dashboard en backend: {}", e.getMessage());
        }
        return Collections.emptyMap();
    }

    /**
     * Verifica la salud y conectividad de red contra el backend consultando {@code GET /v3/api-docs}
     * sin autenticación y con timeout acotado de 3 segundos.
     *
     * @return {@code true} si el backend responde HTTP 200; {@code false} si no es alcanzable o falla
     */
    public boolean checkHealth() {
        try {
            // Sobrescribe el timeout estándar de 4s a 3s y descarta el cuerpo para minimizar latencia en diagnóstico
            HttpRequest req = newRequestBuilder("/v3/api-docs", null)
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Garantiza coherencia entre {@code price} y {@code unitPrice} en el DTO recibido del backend,
     * rellenando {@code price} cuando el backend solo serializa {@code unitPrice}.
     *
     * @param dto instancia de producto a normalizar
     */
    private void normalizePrice(CoffeeProductDto dto) {
        if (dto != null && dto.getPrice() == null && dto.getUnitPrice() != null) {
            dto.setPrice(dto.getUnitPrice());
        }
    }
}
