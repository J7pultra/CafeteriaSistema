package com.sistemacafe.mcp.controller;

import com.sistemacafe.mcp.tools.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.*;

/**
 * Controlador REST y puente HTTP para la invocación directa de herramientas MCP.
 *
 * <p>Complementa el transporte nativo MCP SSE ({@code /mcp/sse}) ofreciendo endpoints JSON
 * consumibles desde el backend principal o herramientas de prueba:</p>
 * <ul>
 *   <li>{@code GET /healthz}: estado de vida del servicio y metadatos de transporte.</li>
 *   <li>{@code GET /api/tools/list}: catálogo de las 27 herramientas canónicas desde caché estática inmutable.</li>
 *   <li>{@code POST /api/tools/call}: ejecución síncrona de herramientas delegada a
 *       {@link Schedulers#boundedElastic()} para evitar bloquear el event loop reactivo de WebFlux
 *       mientras {@code BackendApiClient} ejecuta I/O HTTP hacia {@code backend:8080}.</li>
 * </ul>
 *
 * <p>Además garantiza trazabilidad distribuida mediante la cabecera {@code X-Correlation-Id},
 * propagándola hacia {@link MDC} ({@code traceId}) y devolviéndola junto con {@code Server-Timing}.</p>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@CrossOrigin(origins = "*", exposedHeaders = {"X-Correlation-Id", "Server-Timing"})
public class ToolRestController {

    /** Clave de SLF4J MDC empleada para correlacionar logs del hilo ejecutor con el cliente llamante. */
    private static final String TRACE_KEY = "traceId";

    /** Respuesta preconstruida e inmutable del endpoint {@code /api/tools/list} (latencia O(1)). */
    private static final Map<String, Object> CACHED_TOOLS_LIST_RESPONSE = buildStaticToolsCatalog();

    /** Servicio de herramientas de catálogo de productos. */
    private final CatalogTools catalogTools;
    /** Servicio de herramientas de control y reposición de inventario. */
    private final InventoryTools inventoryTools;
    /** Servicio de herramientas de rastreo, listado y actualización de órdenes. */
    private final OrderTools orderTools;
    /** Servicio de herramientas de perfil de clientes, puntos y descuentos de lealtad. */
    private final CustomerLoyaltyTools customerLoyaltyTools;
    /** Servicio de herramientas paramétricas de extracción, blends y salud del sistema. */
    private final BaristaExtractionTools baristaExtractionTools;
    /** Servicio de herramientas de información del negocio y organigrama filtrado por rol. */
    private final BusinessOrganizationTools businessOrganizationTools;

    /**
     * Construye al arranque de clase el catálogo estático e inmutable de las 27 herramientas
     * canónicas expuestas por el puente REST (agrupadas por dominio de negocio).
     *
     * @return mapa inmutable con {@code totalTools} y la lista de descriptores {@code tools}
     */
    private static Map<String, Object> buildStaticToolsCatalog() {
        List<Map<String, Object>> tools = List.of(
                // Catalog Tools (8 herramientas canónicas expuestas en el puente REST)
                toolMeta("listar_productos", "Lista todos los cafés disponibles en el catálogo con precio, tueste y stock."),
                toolMeta("buscar_producto_sku", "Busca la ficha de un café por su código SKU."),
                toolMeta("buscar_cafe_origen", "Encuentra cafés por país o región de origen."),
                toolMeta("filtrar_por_tueste_categoria", "Filtra cafés por nivel de tueste y/o categoría."),
                toolMeta("recomendar_por_notas_sabor", "Recomienda granos por afinidad a notas de sabor y cata."),
                toolMeta("crear_producto_cafe", "Crea un nuevo café en el catálogo con precio, tueste, origen y stock."),
                toolMeta("actualizar_precio_producto", "Actualiza el precio de venta de un café dado su SKU."),
                toolMeta("desactivar_producto_catalogo", "Desactiva temporalmente un café de la venta al público."),
                // Inventory Tools (5)
                toolMeta("consultar_stock", "Consulta stock físico disponible por código SKU."),
                toolMeta("ajustar_stock_inventario", "Ajusta existencias por INGRESO, EGRESO o AJUSTE físico."),
                toolMeta("reabastecer_cafe", "Reabastece kilogramos a un lote de café agotado o bajo."),
                toolMeta("alerta_stock_critico", "Lista cafés con existencias críticas que requieren reposición."),
                toolMeta("resumen_global_inventario", "Balance general de bodega: total cafés, kg en almacén y valorización."),
                // Order Tools (6)
                toolMeta("rastrear_orden", "Rastrea el progreso y tiempo estimado de una orden por su código ORD."),
                toolMeta("listar_ordenes_recientes", "Devuelve los pedidos más recientes de la cafetería."),
                toolMeta("listar_ordenes_por_estado", "Filtra órdenes por PENDING, PREPARING, READY, DELIVERED, CANCELLED."),
                toolMeta("actualizar_estado_orden", "Avanza el estado de un pedido (ej: a READY o DELIVERED)."),
                toolMeta("cancelar_orden_pedido", "Cancela una orden activa registrando el motivo."),
                toolMeta("consultar_ordenes_cliente", "Historial completo de pedidos por correo del cliente."),
                // Customer Loyalty Tools (3)
                toolMeta("consultar_cliente_email", "Consulta perfil, nivel de membresía (Bronce, Plata, Oro, Platino) y puntos."),
                toolMeta("consultar_puntos_lealtad", "Consulta saldo de puntos y cuánto falta para subir de categoría."),
                toolMeta("calcular_descuento_fidelidad", "Calcula descuento y monto a pagar según nivel de fidelidad."),
                // Barista Extraction Tools (3)
                toolMeta("calcular_receta_extraccion", "Calcula ratio de agua, molienda y tiempos para V60, Chemex, Aeropress, Espresso."),
                toolMeta("formular_blend_cafe", "Formulación de mezclas de orígenes para espresso, bebidas con leche o cold brew."),
                toolMeta("diagnosticar_salud_sistema", "Diagnóstico integral del servidor MCP y conectividad con el backend."),
                // Business Knowledge & Organization Tools (2)
                toolMeta("consultar_info_negocio", "Consulta información pública verificada de Sistema Café: historia, sucursales, horarios, pagos, políticas, lealtad y contacto."),
                toolMeta("consultar_estructura_organizacional", "Consulta la estructura organizacional filtrada estrictamente por el rol del solicitante.")
        );
        return Map.of("totalTools", tools.size(), "tools", tools);
    }

    /**
     * Endpoint ligero de health check utilizado por Docker, balanceadores y pruebas de humo.
     *
     * @return respuesta reactiva HTTP 200 con metadatos del servicio y modos de transporte
     */
    @GetMapping("/healthz")
    public Mono<ResponseEntity<Map<String, Object>>> health() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "servidor-service-mcp",
                "version", "1.1.0",
                "toolCount", 27,
                "transport", "SSE (/mcp/sse) + HTTP Bridge (/api/tools/call)"
        )));
    }

    /**
     * Expone el listado de herramientas disponibles sirviendo la referencia inmutable precalculada.
     *
     * @return respuesta reactiva HTTP 200 con el total y descriptores de las 27 herramientas
     */
    @GetMapping("/api/tools/list")
    public Mono<ResponseEntity<Map<String, Object>>> listTools() {
        return Mono.just(ResponseEntity.ok(CACHED_TOOLS_LIST_RESPONSE));
    }

    /**
     * Ejecuta una herramienta MCP vía HTTP JSON ({@code {"name": "...", "arguments": {...}}}).
     *
     * <p>Aísla la ejecución bloqueante sobre {@link Schedulers#boundedElastic()}, propaga el
     * {@code traceId} mediante {@link MDC} hacia {@code BackendApiClient}, mide la latencia en
     * milisegundos para la cabecera {@code Server-Timing} y captura errores devolviendo HTTP 500
     * con traza estructurada.</p>
     *
     * @param incomingCorrelationId identificador opcional de correlación recibido en cabecera HTTP
     * @param request cuerpo JSON con el nombre de la herramienta ({@code name}) y su mapa de argumentos ({@code arguments})
     * @return respuesta reactiva con el resultado envuelto en {@code result} y {@code structured_content}
     */
    @PostMapping("/api/tools/call")
    public Mono<ResponseEntity<Map<String, Object>>> executeTool(
            @RequestHeader(value = "X-Correlation-Id", required = false) String incomingCorrelationId,
            @RequestBody Map<String, Object> request) {
        // Marca temporal inicial en nanosegundos para calcular duración exacta de ejecución
        long startNanos = System.nanoTime();
        String toolName = (String) request.get("name");
        @SuppressWarnings("unchecked")
        Map<String, Object> args = request.containsKey("arguments") && request.get("arguments") instanceof Map<?, ?>
                ? (Map<String, Object>) request.get("arguments")
                : Collections.emptyMap();

        // Preserva el X-Correlation-Id entrante del backend/gateway o genera uno nuevo de 16 caracteres
        String traceId = (incomingCorrelationId != null && !incomingCorrelationId.isBlank())
                ? incomingCorrelationId.trim()
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        // Validación temprana: rechaza inmediatamente con HTTP 400 si falta el nombre de la tool
        if (toolName == null || toolName.isBlank()) {
            return Mono.just(ResponseEntity.badRequest()
                    .header("X-Correlation-Id", traceId)
                    .body(Map.of("error", "El campo 'name' es obligatorio", "traceId", traceId)));
        }

        // Despacha la ejecución síncrona en boundedElastic para no bloquear los hilos del event loop de Netty
        return Mono.fromCallable(() -> {
            // Inyecta traceId en MDC del hilo trabajador para que BackendApiClient lo propague al backend
            MDC.put(TRACE_KEY, traceId);
            try {
                Object result = dispatchTool(toolName, args);
                double durationMs = (System.nanoTime() - startNanos) / 1_000_000.0;
                log.info("[traceId={}] Tool MCP={} ejecutada en {} ms", traceId, toolName, String.format(Locale.US, "%.2f", durationMs));

                // Expone tanto 'result' como 'structured_content' para compatibilidad con distintos clientes puente
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("status", "SUCCESS");
                response.put("tool", toolName);
                response.put("traceId", traceId);
                response.put("durationMs", Math.round(durationMs * 100.0) / 100.0);
                response.put("result", result);
                response.put("structured_content", result);
                return ResponseEntity.ok()
                        .header("X-Correlation-Id", traceId)
                        .header("Server-Timing", String.format(Locale.US, "mcp_tool;dur=%.2f", durationMs))
                        .body(response);
            } finally {
                // Limpieza obligatoria del MDC antes de devolver el hilo al pool boundedElastic
                MDC.remove(TRACE_KEY);
            }
        })
        .subscribeOn(Schedulers.boundedElastic())
        .onErrorResume(e -> {
            // Convierte excepciones (ej. tool desconocida o error inesperado) en payload HTTP 500 trazable
            log.error("[traceId={}] Error ejecutando tool {}: {}", traceId, toolName, e.getMessage(), e);
            return Mono.just(ResponseEntity.internalServerError()
                    .header("X-Correlation-Id", traceId)
                    .body(Map.of(
                            "status", "ERROR",
                            "tool", toolName,
                            "traceId", traceId,
                            "error", e.getMessage() != null ? e.getMessage() : "Error interno ejecutando herramienta"
                    )));
        });
    }

    /**
     * Enruta la invocación hacia el método de servicio correspondiente admitiendo nombres canónicos
     * en español y alias históricos en inglés, así como múltiples sinónimos de claves en {@code args}.
     *
     * @param name nombre de la herramienta o alias legado solicitado
     * @param args diccionario de argumentos enviado por el cliente
     * @return resultado devuelto por el servicio de dominio
     * @throws IllegalArgumentException si el nombre de la herramienta no corresponde a ningún caso soportado
     */
    private Object dispatchTool(String name, Map<String, Object> args) {
        return switch (name) {
            // Dominio Catálogo (acepta alias en inglés y nombres de parámetros flexibles)
            case "listar_productos", "list_products" -> catalogTools.listarProductos(getBool(args, "soloActivos", "activeOnly"));
            case "buscar_producto_sku", "search_sku" -> catalogTools.buscarProductoSku(getStr(args, "sku"));
            case "buscar_cafe_origen", "search_origin" -> catalogTools.buscarCafeOrigen(getStr(args, "origen", "origin", "origin_keyword"));
            case "filtrar_por_tueste_categoria", "filter_roast_category" -> catalogTools.filtrarPorTuesteCategoria(
                    getStr(args, "tueste", "roastLevel", "roast_level"),
                    getStr(args, "categoria", "category")
            );
            case "recomendar_por_notas_sabor", "recommend_by_flavor" -> catalogTools.recomendarPorNotasSabor(
                    getStr(args, "notasDeseadas", "desired_notes", "notes")
            );
            case "crear_producto_cafe", "add_product" -> catalogTools.crearProductoCafe(
                    getStr(args, "nombre", "name"),
                    getDouble(args, "precio", "price", "unitPrice"),
                    getStr(args, "tueste", "roast_level", "roastLevel"),
                    getStr(args, "origen", "origin"),
                    getStr(args, "categoria", "category"),
                    getInt(args, "stockInicial", "stock_quantity", "stock"),
                    getStr(args, "notasCata", "flavorNotes", "description", "descripcion")
            );
            case "actualizar_precio_producto", "update_price" -> catalogTools.actualizarPrecioProducto(
                    getStr(args, "sku"),
                    getDouble(args, "nuevoPrecio", "new_price", "price")
            );
            case "desactivar_producto_catalogo", "deactivate_product" -> catalogTools.desactivarProductoCatalogo(getStr(args, "sku"));

            // Dominio Inventario
            case "consultar_stock", "check_stock" -> inventoryTools.consultarStock(getStr(args, "sku"));
            case "ajustar_stock_inventario", "adjust_stock" -> inventoryTools.ajustarStockInventario(
                    getStr(args, "sku"),
                    getInt(args, "cantidad", "quantity"),
                    getStr(args, "tipoMovimiento", "movement_type")
            );
            case "reabastecer_cafe", "restock_coffee" -> inventoryTools.reabastecerCafe(
                    getStr(args, "sku"),
                    getInt(args, "cantidadKg", "quantity", "cantidad")
            );
            case "alerta_stock_critico", "get_low_stock" -> inventoryTools.alertaStockCritico(getInt(args, "umbral", "threshold"));
            case "resumen_global_inventario", "get_inventory_summary" -> inventoryTools.resumenGlobalInventario();

            // Dominio Órdenes
            case "rastrear_orden", "track_order" -> orderTools.rastrearOrden(getStr(args, "numeroOrden", "order_number", "orderNumber"));
            case "listar_ordenes_recientes", "list_recent_orders" -> orderTools.listarOrdenesRecientes(getInt(args, "limite", "limit"));
            case "listar_ordenes_por_estado", "list_orders_by_status" -> orderTools.listarOrdenesPorEstado(getStr(args, "estado", "status"));
            case "actualizar_estado_orden", "update_order_status" -> orderTools.actualizarEstadoOrden(
                    getStr(args, "numeroOrden", "order_number"),
                    getStr(args, "nuevoEstado", "new_status", "status")
            );
            case "cancelar_orden_pedido", "cancel_order" -> orderTools.cancelarOrdenPedido(
                    getStr(args, "numeroOrden", "order_number"),
                    getStr(args, "motivo", "reason")
            );
            case "consultar_ordenes_cliente", "get_customer_orders" -> orderTools.consultarOrdenesCliente(
                    getStr(args, "emailCliente", "customer_email", "email")
            );

            // Dominio Fidelización y Clientes
            case "consultar_cliente_email", "get_customer_profile" -> customerLoyaltyTools.consultarClienteEmail(getStr(args, "email", "customer_email"));
            case "consultar_puntos_lealtad", "get_loyalty_points" -> customerLoyaltyTools.consultarPuntosLealtad(getStr(args, "email", "customer_email"));
            case "calcular_descuento_fidelidad", "calculate_loyalty_discount" -> customerLoyaltyTools.calcularDescuentoFidelidad(
                    getStr(args, "email", "customer_email"),
                    getDouble(args, "montoTotal", "total_amount", "amount")
            );

            // Dominio Barismo y Diagnóstico Técnico
            case "calcular_receta_extraccion", "get_barista_recipe" -> baristaExtractionTools.calcularRecetaExtraccion(
                    getStr(args, "metodo", "method"),
                    getDouble(args, "gramosCafe", "coffee_grams", "grams"),
                    getStr(args, "nivelTueste", "roast_level", "roast")
            );
            case "formular_blend_cafe", "get_blend_formulation" -> baristaExtractionTools.formularBlendCafe(
                    getStr(args, "perfilDeseado", "intensity_preference", "profile")
            );
            case "diagnosticar_salud_sistema", "check_system_health" -> baristaExtractionTools.diagnosticarSaludSistema();

            // Dominio Conocimiento del Negocio y Organización (RBAC/PBAC)
            case "consultar_info_negocio", "get_business_info" -> businessOrganizationTools.consultarInfoNegocio(
                    getStr(args, "tema", "topic")
            );
            case "consultar_estructura_organizacional", "get_organizational_structure" -> businessOrganizationTools.consultarEstructuraOrganizacional(
                    getStr(args, "rolUsuario", "user_role", "role")
            );

            default -> throw new IllegalArgumentException("Herramienta no reconocida en el Servidor MCP: " + name);
        };
    }

    /**
     * Crea una entrada de metadato inmutable para el catálogo estático de {@code /api/tools/list}.
     *
     * @param name nombre canónico de la herramienta
     * @param desc descripción resumida del propósito de la herramienta
     * @return mapa inmutable con {@code name} y {@code description}
     */
    private static Map<String, Object> toolMeta(String name, String desc) {
        return Map.of("name", name, "description", desc);
    }

    /**
     * Extrae un argumento de tipo cadena probando en orden las claves candidatas; si el valor es
     * una lista (ej. notas de sabor en JSON), la concatena separada por comas.
     *
     * @param args mapa de argumentos recibido
     * @param keys nombres posibles del parámetro en español o inglés
     * @return valor convertido a {@link String} o {@code null} si ninguna clave existe
     */
    private String getStr(Map<String, Object> args, String... keys) {
        for (String k : keys) {
            Object val = args.get(k);
            if (val != null) {
                // Soporta listas JSON enviadas por algunos clientes LLM y las aplana a texto separado por comas
                if (val instanceof List<?> l) {
                    return String.join(", ", l.stream().map(Object::toString).toList());
                }
                return val.toString();
            }
        }
        return null;
    }

    /**
     * Extrae un argumento decimal admitiendo tanto instancias {@link Number} como cadenas numéricas.
     *
     * @param args mapa de argumentos recibido
     * @param keys nombres posibles del parámetro
     * @return valor {@link Double} o {@code null} si está ausente o no es parseable
     */
    private Double getDouble(Map<String, Object> args, String... keys) {
        for (String k : keys) {
            Object val = args.get(k);
            if (val instanceof Number n) return n.doubleValue();
            if (val instanceof String s && !s.isBlank()) {
                try { return Double.parseDouble(s); } catch (Exception ignored) {}
            }
        }
        return null;
    }

    /**
     * Extrae un argumento entero admitiendo tanto instancias {@link Number} como cadenas numéricas.
     *
     * @param args mapa de argumentos recibido
     * @param keys nombres posibles del parámetro
     * @return valor {@link Integer} o {@code null} si está ausente o no es parseable
     */
    private Integer getInt(Map<String, Object> args, String... keys) {
        for (String k : keys) {
            Object val = args.get(k);
            if (val instanceof Number n) return n.intValue();
            if (val instanceof String s && !s.isBlank()) {
                try { return Integer.parseInt(s); } catch (Exception ignored) {}
            }
        }
        return null;
    }

    /**
     * Extrae un argumento booleano admitiendo valores {@link Boolean} o cadenas {@code "true"}/{@code "false"}.
     *
     * @param args mapa de argumentos recibido
     * @param keys nombres posibles del parámetro
     * @return valor {@link Boolean} o {@code null} si ninguna clave coincide
     */
    private Boolean getBool(Map<String, Object> args, String... keys) {
        for (String k : keys) {
            Object val = args.get(k);
            if (val instanceof Boolean b) return b;
            if (val instanceof String s) return Boolean.parseBoolean(s);
        }
        return null;
    }
}
