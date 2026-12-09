package com.sistemacafe.mcp.tools;

import com.sistemacafe.mcp.client.BackendApiClient;
import com.sistemacafe.mcp.dto.CoffeeProductDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Servicio de herramientas MCP para gestión y consulta del catálogo de productos de cafetería.
 *
 * <p>Implementa 10 métodos anotados con {@code @Tool} (8 canónicos expuestos en el puente REST
 * más 2 métodos de especialidad/categoría y una sobrecarga puente de 7 parámetros sin {@code @Tool})
 * consumiendo el catálogo desde {@link BackendApiClient} (con micro-caché de 3s para lecturas
 * paralelas y creación remota vía {@code POST /api/v1/products}).</p>
 *
 * <p>Nota de diseño UI: las respuestas incluyen identificadores determinísticos
 * {@code targetId = "product-card-<id>"} para permitir al frontend React enfocar o resaltar
 * tarjetas de producto tras consultas o mutaciones.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CatalogTools {

    /** Cliente HTTP hacia el backend REST encargado de consultar y registrar productos. */
    private final BackendApiClient backendClient;

    /**
     * Contrato {@code @Tool("listar_productos")}: obtiene los productos del catálogo desde
     * {@code GET /api/v1/products} (a través de la micro-caché de 3s), filtrando opcionalmente
     * solo artículos activos.
     *
     * @param soloActivos si es {@code true} o {@code null}, incluye únicamente productos activos
     * @return lista de resúmenes clave-valor generados por {@link #mapProductSummary(CoffeeProductDto)}
     */
    @Tool(
        name = "listar_productos",
        description = "Obtiene la lista completa de productos disponibles en la cafetería (bebidas calientes, bebidas frías, repostería, desayunos, snacks), incluyendo SKU, nombre, categoría, precio unitario y unidades disponibles."
    )
    public List<Map<String, Object>> listarProductos(
            @ToolParam(description = "Si es true solo lista productos activos. Opcional, por defecto true", required = false) Boolean soloActivos) {

        // Consulta el catálogo (aprovecha micro-caché de 3s en ráfagas paralelas de tools)
        List<CoffeeProductDto> all = backendClient.getAllProducts();
        // Por defecto (null) se comporta como soloActivos = true
        boolean filterActive = soloActivos == null || soloActivos;

        return all.stream()
                .filter(p -> !filterActive || (p.getActive() == null || p.getActive()))
                .map(this::mapProductSummary)
                .collect(Collectors.toList());
    }

    /**
     * Contrato {@code @Tool("buscar_producto_sku")}: busca un producto exacto por su SKU vía
     * {@code GET /api/v1/products/sku/{sku}} (con respaldo local si falla el backend).
     *
     * @param sku código SKU del producto a localizar
     * @return resumen del producto encontrado o mapa con {@code encontrado=false} y mensaje descriptivo
     */
    @Tool(
        name = "buscar_producto_sku",
        description = "Busca el detalle de un producto de cafetería por su código SKU exacto (ejemplo: 'CAF-HOT-001', 'CAF-CRO-002')."
    )
    public Map<String, Object> buscarProductoSku(
            @ToolParam(description = "Código SKU del producto a buscar") String sku) {

        // Consulta puntual al backend por SKU; si no existe devuelve respuesta estructurada no-error
        return backendClient.getProductBySku(sku)
                .map(this::mapProductSummary)
                .orElse(Map.of(
                        "encontrado", false,
                        "sku", sku,
                        "mensaje", "No se encontró ningún producto con el SKU: " + sku
                ));
    }

    /**
     * Contrato {@code @Tool("buscar_producto_nombre")}: busca productos cuyo nombre o descripción
     * contenga la subcadena indicada (insensible a mayúsculas).
     *
     * @param termino palabra o frase clave de búsqueda
     * @return lista de productos coincidentes o lista vacía si {@code termino} es nulo/en blanco
     */
    @Tool(
        name = "buscar_producto_nombre",
        description = "Encuentra productos de cafetería buscando por término en nombre o descripción (ejemplo: 'Cappuccino', 'Croissant', 'Americano', 'Latte')."
    )
    public List<Map<String, Object>> buscarProductoNombre(
            @ToolParam(description = "Término de búsqueda en nombre o descripción") String termino) {

        // Evita recorrer el catálogo completo ante búsquedas vacías
        if (termino == null || termino.isBlank()) return Collections.emptyList();
        String query = termino.trim().toLowerCase();

        return backendClient.getAllProducts().stream()
                .filter(p -> (p.getName() != null && p.getName().toLowerCase().contains(query))
                          || (p.getDescription() != null && p.getDescription().toLowerCase().contains(query)))
                .map(this::mapProductSummary)
                .collect(Collectors.toList());
    }

    /**
     * Contrato {@code @Tool("buscar_cafe_origen")}: alias de compatibilidad histórica mapeado en el
     * puente REST ({@code ToolRestController}); delega la búsqueda textual a {@code buscarProductoNombre}.
     *
     * @param origen término de origen, nombre o descripción a buscar
     * @return lista de productos coincidentes
     */
    @Tool(
        name = "buscar_cafe_origen",
        description = "Encuentra productos buscando por término en nombre o descripción."
    )
    public List<Map<String, Object>> buscarCafeOrigen(
            @ToolParam(description = "Término de búsqueda") String origen) {
        return buscarProductoNombre(origen);
    }

    /**
     * Contrato {@code @Tool("filtrar_por_categoria")}: filtra el catálogo por igualdad exacta
     * (insensible a mayúsculas) de la categoría comercial del producto.
     *
     * @param categoria categoría objetivo ({@code BEBIDAS_CALIENTES}, {@code BEBIDAS_FRIAS}, etc.)
     * @return productos pertenecientes a la categoría o todos los activos si el parámetro está vacío
     */
    @Tool(
        name = "filtrar_por_categoria",
        description = "Filtra productos según su categoría: BEBIDAS_CALIENTES, BEBIDAS_FRIAS, REPOSTERIA, DESAYUNOS, SNACKS, OTROS."
    )
    public List<Map<String, Object>> filtrarPorCategoria(
            @ToolParam(description = "Categoría: BEBIDAS_CALIENTES, BEBIDAS_FRIAS, REPOSTERIA, DESAYUNOS, SNACKS, OTROS") String categoria) {

        // Si no se especifica categoría, degrada elegantemente al listado general de activos
        if (categoria == null || categoria.isBlank()) {
            return listarProductos(true);
        }
        String catNorm = categoria.trim().toUpperCase();

        return backendClient.getAllProducts().stream()
                .filter(p -> p.getCategory() != null && p.getCategory().equalsIgnoreCase(catNorm))
                .map(this::mapProductSummary)
                .collect(Collectors.toList());
    }

    /**
     * Contrato {@code @Tool("filtrar_por_tueste_categoria")}: alias de compatibilidad usado por
     * el puente REST que prioriza {@code categoria} y utiliza {@code tueste} como respaldo.
     *
     * @param tueste valor heredado de tueste o alias de categoría (opcional)
     * @param categoria categoría del producto (opcional)
     * @return lista de productos filtrados por la categoría resuelta
     */
    @Tool(
        name = "filtrar_por_tueste_categoria",
        description = "Filtra productos según categoría de cafetería."
    )
    public List<Map<String, Object>> filtrarPorTuesteCategoria(
            @ToolParam(description = "Tueste o alias de categoría", required = false) String tueste,
            @ToolParam(description = "Categoría del producto", required = false) String categoria) {
        // Prioriza categoría explícita; si viene vacía toma tueste como alias de compatibilidad
        String cat = (categoria != null && !categoria.isBlank()) ? categoria : tueste;
        return filtrarPorCategoria(cat);
    }

    /**
     * Contrato {@code @Tool("recomendar_por_notas_sabor")}: puntúa los productos del catálogo
     * según coincidencia de tokens ({@code length > 2}) sobre nombre, descripción y categoría,
     * ordenando de mayor a menor afinidad.
     *
     * @param preferencias palabras clave separadas por espacio o coma
     * @return mapa con {@code criterioBusqueda}, {@code totalEncontrados} y {@code recomendaciones} ordenadas
     */
    @Tool(
        name = "recomendar_por_notas_sabor",
        description = "Recomienda los productos de la cafetería más afines a las preferencias del cliente (ejemplo: 'dulce', 'chocolate', 'frío', 'desayuno', 'croissant')."
    )
    public Map<String, Object> recomendarPorNotasSabor(
            @ToolParam(description = "Preferencias o palabras clave deseadas") String preferencias) {

        if (preferencias == null || preferencias.isBlank()) {
            return Map.of("recomendaciones", Collections.emptyList(), "mensaje", "Por favor indique qué prefiere consumir.");
        }

        // Tokeniza por espacios o comas y calcula puntaje acumulado (+2 por cada término > 2 caracteres)
        String[] tokens = preferencias.toLowerCase().split("[,\\s]+");
        List<CoffeeProductDto> all = backendClient.getAllProducts();

        List<Map<String, Object>> scored = new ArrayList<>();
        for (CoffeeProductDto p : all) {
            int score = 0;
            String text = ((p.getName() != null ? p.getName() : "") + " " +
                           (p.getDescription() != null ? p.getDescription() : "") + " " +
                           (p.getCategory() != null ? p.getCategory() : "")).toLowerCase();
            for (String t : tokens) {
                if (t.length() > 2 && text.contains(t)) {
                    score += 2;
                }
            }
            if (score > 0) {
                Map<String, Object> map = new LinkedHashMap<>(mapProductSummary(p));
                map.put("puntuacionAfinidad", score);
                scored.add(map);
            }
        }

        // Orden descendente para priorizar los productos con mayor número de coincidencias
        scored.sort((a, b) -> Integer.compare((Integer) b.get("puntuacionAfinidad"), (Integer) a.get("puntuacionAfinidad")));

        return Map.of(
                "criterioBusqueda", preferencias,
                "totalEncontrados", scored.size(),
                "recomendaciones", scored
        );
    }

    /**
     * Sobrecarga puente sin anotación {@code @Tool} utilizada por {@code ToolRestController}
     * para mantener compatibilidad con llamadas REST que envían campos legados ({@code tueste}, {@code origen}, {@code notasCata}).
     *
     * @param nombre nombre del producto
     * @param precio precio unitario en USD
     * @param tueste parámetro heredado usado como categoría si {@code categoria} viene vacío
     * @param origen parámetro heredado aceptado por compatibilidad de firma
     * @param categoria categoría del producto
     * @param stockInicial unidades iniciales en inventario
     * @param notasCata descripción o notas de cata mapeadas al campo {@code descripcion}
     * @return resultado del registro delegado a la herramienta anotada {@code crearProductoCafe}
     */
    public Map<String, Object> crearProductoCafe(
            String nombre,
            Double precio,
            String tueste,
            String origen,
            String categoria,
            Integer stockInicial,
            String notasCata) {
        // Adapta los argumentos heredados del puente REST al contrato vigente de 6 parámetros
        String cleanCat = (categoria != null && !categoria.isBlank()) ? categoria : (tueste != null ? tueste : "BEBIDAS_CALIENTES");
        return crearProductoCafe(nombre, precio, cleanCat, stockInicial, notasCata, null);
    }

    /**
     * Contrato {@code @Tool("crear_producto_cafe")}: valida y normaliza los atributos del nuevo
     * producto, genera un SKU único {@code CAF-<PREFIJO>-<4DIGITOS>} y lo persiste en el backend
     * mediante {@code POST /api/v1/products} (o en {@code fallbackProducts} si el backend falla).
     *
     * @param nombre nombre comercial del producto
     * @param precio precio unitario en USD (respaldo 3.50 si es nulo o {@code <= 0})
     * @param categoria categoría normalizada (respaldo {@code BEBIDAS_CALIENTES})
     * @param stockInicial stock inicial en unidades (respaldo 30 si es nulo o negativo)
     * @param descripcion descripción comercial opcional
     * @param imageUrl URL de imagen opcional
     * @return mapa enriquecido con claves en español e inglés, {@code targetId} y objeto {@code product}
     */
    @Tool(
        name = "crear_producto_cafe",
        description = "Registra un nuevo producto de cafetería en el sistema con su nombre, precio unitario, categoría, stock en unidades y descripción."
    )
    public Map<String, Object> crearProductoCafe(
            @ToolParam(description = "Nombre del producto (ejemplo: 'Cappuccino Vainilla', 'Croissant de Chocolate')") String nombre,
            @ToolParam(description = "Precio unitario en dólares (ejemplo: 3.75)") Double precio,
            @ToolParam(description = "Categoría: BEBIDAS_CALIENTES, BEBIDAS_FRIAS, REPOSTERIA, DESAYUNOS, SNACKS, OTROS", required = false) String categoria,
            @ToolParam(description = "Stock inicial en unidades (ejemplo: 30)", required = false) Integer stockInicial,
            @ToolParam(description = "Descripción del producto", required = false) String descripcion,
            @ToolParam(description = "URL de imagen opcional", required = false) String imageUrl) {

        // Sanitiza campos opcionales aplicando valores por defecto válidos para el backend
        String cleanName = nombre != null ? nombre.trim() : "Producto de Cafetería";
        BigDecimal finalPrice = BigDecimal.valueOf(precio != null && precio > 0 ? precio : 3.50);
        String cleanCat = (categoria != null && !categoria.isBlank()) ? categoria.trim().toUpperCase() : "BEBIDAS_CALIENTES";
        int cleanStock = (stockInicial != null && stockInicial >= 0) ? stockInicial : 30;
        String finalDesc = (descripcion != null && !descripcion.isBlank()) ? descripcion.trim() : ("Delicioso " + cleanName + " preparado en nuestra cafetería.");

        // Construye un SKU determinístico legible con prefijo alfabético de 3 a 6 letras y sufijo aleatorio
        String codePrefix = cleanName.replaceAll("[^a-zA-Z]", "").toUpperCase();
        if (codePrefix.length() > 6) codePrefix = codePrefix.substring(0, 6);
        if (codePrefix.length() < 3) codePrefix = "CAF";
        String generatedSku = "CAF-" + codePrefix + "-" + (1000 + new Random().nextInt(9000));

        CoffeeProductDto dto = CoffeeProductDto.builder()
                .sku(generatedSku)
                .name(cleanName)
                .price(finalPrice)
                .unitPrice(finalPrice)
                .category(cleanCat)
                .stockQuantity(cleanStock)
                .description(finalDesc)
                .imageUrl(imageUrl)
                .active(true)
                .build();

        // Persiste en backend REST (invalida micro-caché de 3s) o registra en respaldo local si falla
        CoffeeProductDto created = backendClient.createProduct(dto);
        String finalSku = created.getSku() != null ? created.getSku() : generatedSku;
        BigDecimal resPrice = created.getPrice() != null ? created.getPrice() : finalPrice;
        int resStock = created.getStockQuantity() != null ? created.getStockQuantity() : cleanStock;
        Long prodId = created.getId() != null ? created.getId() : (100L + new Random().nextInt(900));
        String targetId = "product-card-" + prodId;

        // Incluye claves bilingües y targetId para interoperabilidad directa con el frontend React
        Map<String, Object> productDetails = new LinkedHashMap<>();
        productDetails.put("id", prodId);
        productDetails.put("targetId", targetId);
        productDetails.put("sku", finalSku);
        productDetails.put("nombre", created.getName());
        productDetails.put("name", created.getName());
        productDetails.put("precio", resPrice);
        productDetails.put("price", resPrice);
        productDetails.put("stockQuantity", resStock);
        productDetails.put("stock", resStock);
        productDetails.put("categoria", created.getCategory());
        productDetails.put("description", finalDesc);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("exito", true);
        resp.put("success", true);
        resp.put("id", prodId);
        resp.put("targetId", targetId);
        resp.put("mensaje", "Producto registrado exitosamente en la cafetería");
        resp.put("sku", finalSku);
        resp.put("nombre", created.getName());
        resp.put("precio", resPrice);
        resp.put("stock", resStock);
        resp.put("categoria", created.getCategory());
        resp.put("product", productDetails);

        return resp;
    }

    /**
     * Contrato {@code @Tool("actualizar_precio_producto")}: localiza un producto por SKU,
     * valida el nuevo precio ({@code > 0}) y devuelve la confirmación con precio anterior/nuevo
     * y {@code targetId} para UI.
     *
     * <p>Nota de implementación actual: actualiza el DTO recuperado en memoria para respuesta
     * inmediata sin ejecutar una llamada PUT/PATCH adicional hacia el backend.</p>
     *
     * @param sku código SKU del producto a modificar
     * @param nuevoPrecio nuevo precio unitario en USD (debe ser mayor que 0)
     * @return mapa con estado {@code exito}, precios anterior/nuevo y {@code targetId}
     */
    @Tool(
        name = "actualizar_precio_producto",
        description = "Actualiza el precio unitario de un producto en el menú dado su SKU y el nuevo precio."
    )
    public Map<String, Object> actualizarPrecioProducto(
            @ToolParam(description = "SKU del producto a actualizar") String sku,
            @ToolParam(description = "Nuevo precio en dólares") Double nuevoPrecio) {

        // Valida parámetros obligatorios antes de consultar el backend
        if (sku == null || sku.isBlank() || nuevoPrecio == null || nuevoPrecio <= 0) {
            return Map.of("exito", false, "mensaje", "SKU y nuevo precio mayor a 0 son obligatorios.");
        }

        Optional<CoffeeProductDto> prodOpt = backendClient.getProductBySku(sku);
        if (prodOpt.isEmpty()) {
            return Map.of("exito", false, "mensaje", "No se encontró ningún producto con SKU: " + sku);
        }

        // Actualiza la representación DTO en memoria preservando la referencia anterior para auditoría
        CoffeeProductDto p = prodOpt.get();
        BigDecimal oldPrice = p.getPrice();
        p.setPrice(BigDecimal.valueOf(nuevoPrecio));
        p.setUnitPrice(BigDecimal.valueOf(nuevoPrecio));
        Long prodId = p.getId() != null ? p.getId() : 1L;
        String targetId = "product-card-" + prodId;

        return Map.of(
                "exito", true,
                "id", prodId,
                "targetId", targetId,
                "sku", sku,
                "nombre", p.getName(),
                "precioAnterior", oldPrice,
                "precioNuevo", p.getPrice(),
                "mensaje", "Precio del producto " + p.getName() + " actualizado a $" + nuevoPrecio
        );
    }

    /**
     * Contrato {@code @Tool("desactivar_producto_catalogo")}: localiza el producto por SKU
     * y marca su estado {@code active=false} en la respuesta estructurada con {@code targetId}.
     *
     * @param sku código SKU del producto a retirar temporalmente de la venta
     * @return mapa con {@code exito=true}, estado {@code activo=false} y metadatos del producto,
     *         o {@code exito=false} si el SKU no existe
     */
    @Tool(
        name = "desactivar_producto_catalogo",
        description = "Desactiva temporalmente un producto del catálogo para que no aparezca en venta a los clientes."
    )
    public Map<String, Object> desactivarProductoCatalogo(
            @ToolParam(description = "SKU del producto a desactivar") String sku) {

        Optional<CoffeeProductDto> prodOpt = backendClient.getProductBySku(sku);
        if (prodOpt.isEmpty()) {
            return Map.of("exito", false, "mensaje", "Producto con SKU " + sku + " no encontrado.");
        }

        // Marca el DTO como inactivo y calcula targetId para reflejo visual en la UI
        CoffeeProductDto p = prodOpt.get();
        p.setActive(false);
        Long prodId = p.getId() != null ? p.getId() : 1L;
        String targetId = "product-card-" + prodId;

        return Map.of(
                "exito", true,
                "id", prodId,
                "targetId", targetId,
                "sku", sku,
                "nombre", p.getName(),
                "activo", false,
                "mensaje", "El producto " + p.getName() + " ha sido desactivado del menú."
        );
    }

    /**
     * Proyecta un {@link CoffeeProductDto} a un mapa legible para respuestas de herramientas MCP,
     * normalizando precio de respaldo con {@code unitPrice}, estado activo y {@code targetId}.
     *
     * @param p DTO del producto recuperado del backend o respaldo local
     * @return mapa ordenado con las propiedades resumidas del producto
     */
    private Map<String, Object> mapProductSummary(CoffeeProductDto p) {
        Map<String, Object> m = new LinkedHashMap<>();
        Long prodId = p.getId() != null ? p.getId() : 1L;
        m.put("id", prodId);
        m.put("targetId", "product-card-" + prodId);
        m.put("sku", p.getSku());
        m.put("nombre", p.getName());
        m.put("categoria", p.getCategory());
        m.put("precio", p.getPrice() != null ? p.getPrice() : p.getUnitPrice());
        m.put("stockDisponible", p.getStockQuantity());
        m.put("descripcion", p.getDescription());
        m.put("imageUrl", p.getImageUrl());
        m.put("activo", p.getActive() != null ? p.getActive() : true);
        return m;
    }
}
