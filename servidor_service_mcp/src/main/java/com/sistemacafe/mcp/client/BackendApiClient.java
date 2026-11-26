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

/**
 * Cliente HTTP nativo para comunicar el Servidor MCP con el Backend REST de Spring Boot.
 * Adapta las respuestas envueltas en ApiResponse&lt;T&gt; y PagedResponse&lt;T&gt; y propaga X-Correlation-Id.
 */
@Slf4j
@Component
public class BackendApiClient {

    private static final String CORRELATION_HEADER = "X-Correlation-Id";
    private static final String MDC_TRACE_KEY = "traceId";

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String authUsername;
    private final String authPassword;
    private final ObjectMapper objectMapper;
    private volatile String cachedToken;

    private final List<CoffeeProductDto> fallbackProducts = new ArrayList<>();

    public BackendApiClient(
            @Value("${backend.base-url:http://backend:8080}") String baseUrl,
            @Value("${backend.auth.username:admin}") String authUsername,
            @Value("${backend.auth.password:admin123}") String authPassword,
            ObjectMapper objectMapper) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.authUsername = authUsername;
        this.authPassword = authPassword;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .build();
    }

    public String getBaseUrl() {
        return this.baseUrl;
    }

    /**
     * Extrae el nodo {@code data} del sobre {@code ApiResponse<T>}; si el payload no usa sobre, retorna la raíz.
     */
    public JsonNode unwrapDataNode(String body) throws Exception {
        if (body == null || body.isBlank()) {
            return objectMapper.missingNode();
        }
        JsonNode root = objectMapper.readTree(body);
        if (root != null && root.isObject() && root.has("success") && root.has("data") && !root.get("data").isNull()) {
            return root.get("data");
        }
        return root;
    }

    private String resolveTraceId() {
        String mdcTrace = MDC.get(MDC_TRACE_KEY);
        if (mdcTrace != null && !mdcTrace.isBlank()) {
            return mdcTrace.trim();
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private HttpRequest.Builder newRequestBuilder(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .header("Accept", "application/json")
                .header(CORRELATION_HEADER, resolveTraceId())
                .timeout(Duration.ofSeconds(4));
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private synchronized String ensureToken() {
        if (cachedToken != null) {
            return cachedToken;
        }
        try {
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
                    this.cachedToken = data.get("accessToken").asText();
                    return this.cachedToken;
                }
            }
        } catch (Exception e) {
            log.warn("No se pudo obtener token de autenticación del backend: {}", e.getMessage());
        }
        return null;
    }

    private void resetTokenIfUnauthorized(int statusCode) {
        if (statusCode == 401) {
            this.cachedToken = null;
        }
    }

    /**
     * Obtiene todos los productos del catálogo (desenvuelve ApiResponse&lt;PagedResponse&gt;).
     */
    public List<CoffeeProductDto> getAllProducts() {
        try {
            String token = ensureToken();
            HttpRequest req = newRequestBuilder("/api/v1/products?page=0&size=100", token).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            resetTokenIfUnauthorized(resp.statusCode());
            if (resp.statusCode() == 200 && resp.body() != null) {
                JsonNode data = unwrapDataNode(resp.body());
                JsonNode contentNode = data.has("content") ? data.get("content") : data;
                if (contentNode.isArray()) {
                    List<CoffeeProductDto> list = new ArrayList<>();
                    for (JsonNode item : contentNode) {
                        CoffeeProductDto p = objectMapper.treeToValue(item, CoffeeProductDto.class);
                        normalizePrice(p);
                        list.add(p);
                    }
                    return list;
                }
            }
        } catch (Exception e) {
            log.warn("Fallo al consultar productos del backend (usando respaldo): {}", e.getMessage());
        }
        return new ArrayList<>(fallbackProducts);
    }

    /**
     * Busca un producto por su código SKU.
     */
    public Optional<CoffeeProductDto> getProductBySku(String sku) {
        if (sku == null || sku.isBlank()) return Optional.empty();
        String cleanSku = sku.trim().toUpperCase();
        try {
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

        return fallbackProducts.stream()
                .filter(p -> cleanSku.equalsIgnoreCase(p.getSku()))
                .findFirst();
    }

    /**
     * Registra un nuevo café en el backend.
     */
    public CoffeeProductDto createProduct(CoffeeProductDto dto) {
        try {
            String token = ensureToken();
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

        long nextId = fallbackProducts.size() + 10L;
        dto.setId(nextId);
        normalizePrice(dto);
        fallbackProducts.add(dto);
        return dto;
    }

    /**
     * Ajusta el stock de un producto alineado con ProductStockUpdateDto (quantity + operation).
     */
    public boolean updateStock(Long productId, int quantity, String movementType) {
        try {
            String token = ensureToken();
            String normalizedType = movementType != null ? movementType.trim().toUpperCase(Locale.ROOT) : "ADD";
            String operation = ("EGRESO".equals(normalizedType) || "REDUCE".equals(normalizedType)) ? "REDUCE" : "ADD";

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
     * Obtiene productos con stock bajo.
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

        return fallbackProducts.stream()
                .filter(p -> p.getStockQuantity() != null && p.getStockQuantity() <= threshold)
                .toList();
    }

    /**
     * Obtiene orden por número de orden.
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
     * Lista órdenes recientes.
     */
    public List<Map<String, Object>> getAllOrders(String status) {
        try {
            String token = ensureToken();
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
     * Actualiza el estado de una orden.
     */
    public boolean updateOrderStatus(Long orderId, String newStatus) {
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
     * Consulta datos de un cliente por email.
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
     * Lista los baristas registrados desde el backend (requiere rol operativo con STAFF_BARISTA_MANAGE).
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
     * Consulta métricas del Dashboard.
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
     * Verifica la salud y conectividad con el backend REST.
     */
    public boolean checkHealth() {
        try {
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

    private void normalizePrice(CoffeeProductDto dto) {
        if (dto != null && dto.getPrice() == null && dto.getUnitPrice() != null) {
            dto.setPrice(dto.getUnitPrice());
        }
    }
}
