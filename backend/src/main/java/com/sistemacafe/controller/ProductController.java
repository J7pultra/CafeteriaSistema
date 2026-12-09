package com.sistemacafe.controller;

import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.dto.ProductRequestDto;
import com.sistemacafe.dto.ProductResponseDto;
import com.sistemacafe.dto.ProductStockUpdateDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.dto.common.PagedResponse;
import com.sistemacafe.service.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Controlador REST para el catálogo comercial de café e inventario operativo bajo {@code /api/v1/products}.
 *
 * <p>Política de acceso diferenciada:
 * <ul>
 *   <li>Lectura pública ({@code GET /api/v1/products/**} permitida en {@code SecurityConfig}): consulta
 *       paginada de catálogo, búsqueda y detalle por ID o SKU para vitrina web y asistente IA.</li>
 *   <li>Gestión de inventario y catálogo: protegida por autoridades PBAC específicas
 *       ({@code PRODUCT_CREATE}, {@code PRODUCT_UPDATE}, {@code PRODUCT_DELETE}, {@code STOCK_ADJUST}).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
@Tag(name = "Productos", description = "Endpoints para la gestión del catálogo de cafetería e inventario comercial")
public class ProductController {

    private final ProductService productService;

    /**
     * Registra un nuevo producto en el catálogo comercial validando unicidad de SKU.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('PRODUCT_CREATE')")}: reservado para administradores.
     *
     * @param requestDto DTO validado con SKU, nombre, precio, categoría, origen y stock inicial
     * @return respuesta HTTP 201 Created con cabecera {@code Location} y DTO del producto creado
     */
    @PostMapping
    @PreAuthorize("hasAuthority('PRODUCT_CREATE')")
    @Operation(summary = "Crear nuevo producto", description = "Registra un nuevo producto de cafetería (requiere permiso PRODUCT_CREATE)")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Producto creado con éxito"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validación de campos fallida"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Conflicto por SKU duplicado")
    })
    public ResponseEntity<ApiResponse<ProductResponseDto>> createProduct(@Valid @RequestBody ProductRequestDto requestDto) {
        // Paso 1: Crear el producto, invalidar cachés Redis de catálogo y actualizar versión de catálogo.
        ProductResponseDto created = productService.createProduct(requestDto);
        // Paso 2: Construir cabecera Location apuntando al nuevo recurso por ID.
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        // Paso 3: Responder HTTP 201 Created.
        return ResponseEntity.created(location).body(ApiResponse.created("Producto creado exitosamente", created));
    }

    /**
     * Consulta el detalle de un producto activo por su ID, servido desde caché Redis {@code product_detail}
     * cuando está disponible.
     *
     * @param id identificador único del producto
     * @return detalle del producto encontrado
     */
    @GetMapping("/{id}")
    @Operation(summary = "Obtener producto por ID", description = "Retorna el detalle completo de un producto por su ID")
    public ResponseEntity<ApiResponse<ProductResponseDto>> getProductById(@PathVariable Long id) {
        // Lectura pública cacheada en Redis (TTL 30m) delegada al servicio de productos.
        return ResponseEntity.ok(ApiResponse.ok("Producto encontrado", productService.getProductById(id)));
    }

    /**
     * Busca un producto por su código comercial único SKU (búsqueda normalizada en mayúsculas).
     *
     * @param sku código SKU del producto
     * @return detalle del producto coincidente
     */
    @GetMapping("/sku/{sku}")
    @Operation(summary = "Obtener producto por SKU", description = "Busca un producto por su código SKU de inventario")
    public ResponseEntity<ApiResponse<ProductResponseDto>> getProductBySku(@PathVariable String sku) {
        // Consultar producto por SKU normalizado mediante caché o consulta directa a PostgreSQL.
        return ResponseEntity.ok(ApiResponse.ok("Producto encontrado", productService.getProductBySku(sku)));
    }

    /**
     * Lista de forma paginada el catálogo activo de productos con filtro opcional por categoría.
     *
     * @param category categoría comercial opcional (ej. {@code SINGLE_ORIGIN}, {@code ESPRESSO_BLEND})
     * @param pageable configuración de paginación y ordenamiento alfabético por defecto
     * @return página de productos activos dentro de {@link PagedResponse}
     */
    @GetMapping
    @Operation(summary = "Listar catálogo de cafetería", description = "Consulta paginada del catálogo de cafetería con filtro opcional por categoría")
    public ResponseEntity<ApiResponse<PagedResponse<ProductResponseDto>>> getAllProducts(
            @RequestParam(required = false) ProductCategory category,
            @PageableDefault(size = 20, sort = "name", direction = Sort.Direction.ASC) Pageable pageable) {
        // Paso 1: Recuperar página desde caché Redis de catálogo o repositorio JPA.
        Page<ProductResponseDto> page = productService.getAllProducts(category, pageable);
        // Paso 2: Empaquetar resultados con metadatos de paginación.
        return ResponseEntity.ok(ApiResponse.fromPage("Catálogo consultado exitosamente", page));
    }

    /**
     * Realiza búsqueda libre sobre nombre, SKU o descripción de productos activos.
     *
     * @param query texto buscado
     * @param pageable parámetros de paginación
     * @return página de productos coincidentes
     */
    @GetMapping("/search")
    @Operation(summary = "Buscar productos", description = "Búsqueda por nombre, SKU o descripción del producto")
    public ResponseEntity<ApiResponse<PagedResponse<ProductResponseDto>>> searchProducts(
            @RequestParam String query,
            @PageableDefault(size = 20) Pageable pageable) {
        // Paso 1: Ejecutar consulta textual de productos activos.
        Page<ProductResponseDto> page = productService.searchProducts(query, pageable);
        // Paso 2: Envolver resultados en respuesta paginada estándar.
        return ResponseEntity.ok(ApiResponse.fromPage("Búsqueda de productos completada", page));
    }

    /**
     * Lista los productos activos cuyo inventario actual se encuentra por debajo del umbral de alerta.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('STOCK_ADJUST')")}: habilitado para baristas y admins
     * responsables de reposición operativa.
     *
     * @param threshold umbral de unidades opcional (por defecto 10 en servicio)
     * @return lista de productos con stock crítico y metadato con conteo total
     */
    @GetMapping("/low-stock")
    @PreAuthorize("hasAuthority('STOCK_ADJUST')")
    @Operation(summary = "Productos con stock bajo", description = "Lista productos cuyo inventario está por debajo del umbral de alerta (default 10 unidades)")
    public ResponseEntity<ApiResponse<List<ProductResponseDto>>> getLowStockProducts(
            @Parameter(description = "Umbral opcional", example = "10") @RequestParam(required = false) Integer threshold) {
        // Paso 1: Consultar productos con existencias críticas (respaldado por caché low_stock_products).
        List<ProductResponseDto> items = productService.getLowStockProducts(threshold);
        // Paso 2: Adjuntar el conteo total en metadata del ApiResponse.
        return ResponseEntity.ok(ApiResponse.ok(
                "Productos con stock crítico consultados",
                items,
                Map.of("count", items.size())
        ));
    }

    /**
     * Actualiza la ficha completa de un producto existente (atributos, precio, categoría y stock).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('PRODUCT_UPDATE')")}: reservado para administradores.
     *
     * @param id identificador del producto a modificar
     * @param requestDto nuevos datos validados del producto
     * @return producto actualizado tras invalidar cachés e incrementar versión Redis
     */
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PRODUCT_UPDATE')")
    @Operation(summary = "Actualizar información de producto", description = "Modifica características, precio, categoría y stock del producto (requiere permiso PRODUCT_UPDATE)")
    public ResponseEntity<ApiResponse<ProductResponseDto>> updateProduct(
            @PathVariable Long id,
            @Valid @RequestBody ProductRequestDto requestDto) {
        // Delegar actualización completa con auditoría, invalidación de cachés y versionado de catálogo.
        return ResponseEntity.ok(ApiResponse.ok("Producto actualizado exitosamente", productService.updateProduct(id, requestDto)));
    }

    /**
     * Ajusta incrementalmente el inventario de un producto (reposiciones positivas o mermas negativas).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('STOCK_ADJUST')")}: accesible a baristas y administradores.
     *
     * @param id identificador del producto
     * @param stockUpdateDto variación de cantidad y motivo del ajuste
     * @return producto actualizado con el nuevo saldo de inventario
     */
    @PatchMapping("/{id}/stock")
    @PreAuthorize("hasAuthority('STOCK_ADJUST')")
    @Operation(summary = "Ajustar stock de producto", description = "Permite incrementar o reducir unidades de stock para reposición o mermas")
    public ResponseEntity<ApiResponse<ProductResponseDto>> updateStock(
            @PathVariable Long id,
            @Valid @RequestBody ProductStockUpdateDto stockUpdateDto) {
        // Ejecutar ajuste de stock auditado, validando que el inventario final no sea negativo.
        return ResponseEntity.ok(ApiResponse.ok("Stock actualizado exitosamente", productService.updateStock(id, stockUpdateDto)));
    }

    /**
     * Desactiva lógicamente un producto ({@code active = false}) retirándolo de la venta pública
     * sin perder referencias en órdenes históricas.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('PRODUCT_DELETE')")}: restringido a administradores.
     *
     * @param id identificador del producto a desactivar
     * @return confirmación vacía HTTP 200 OK
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('PRODUCT_DELETE')")
    @Operation(summary = "Desactivar producto", description = "Desactiva el producto del catálogo comercial (requiere permiso PRODUCT_DELETE)")
    public ResponseEntity<ApiResponse<Void>> deactivateProduct(@PathVariable Long id) {
        // Ejecutar borrado lógico auditado y limpiar cachés Redis asociadas al catálogo.
        productService.deactivateProduct(id);
        return ResponseEntity.ok(ApiResponse.ok("Producto desactivado exitosamente", null));
    }
}
