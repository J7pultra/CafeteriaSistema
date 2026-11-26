package com.sistemacafe.service;

import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.dto.ProductRequestDto;
import com.sistemacafe.dto.ProductResponseDto;
import com.sistemacafe.dto.ProductStockUpdateDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

/**
 * Contrato de servicios para la gestión del catálogo de productos y control de
 * inventario.
 */
public interface ProductService {

    /**
     * Registra un nuevo producto en catálogo normalizando o generando su SKU único.
     *
     * @param requestDto datos del producto a crear
     * @return producto persistido con su identificador y SKU definitivo
     */
    ProductResponseDto createProduct(ProductRequestDto requestDto);

    /**
     * Actualiza la información de un producto existente validando unicidad de SKU.
     *
     * @param id         identificador del producto
     * @param requestDto nuevos datos del producto
     * @return producto actualizado
     */
    ProductResponseDto updateProduct(Long id, ProductRequestDto requestDto);

    /**
     * Obtiene el detalle de un producto por su identificador único.
     *
     * @param id identificador del producto
     * @return detalle del producto encontrado
     */
    ProductResponseDto getProductById(Long id);

    /**
     * Obtiene el detalle de un producto a partir de su código SKU.
     *
     * @param sku código SKU del producto
     * @return detalle del producto correspondiente
     */
    ProductResponseDto getProductBySku(String sku);

    /**
     * Lista productos paginados, opcionalmente filtrados por categoría.
     *
     * @param category categoría opcional para filtrar; si es nula lista los activos
     * @param pageable configuración de paginación y ordenamiento
     * @return página de productos encontrados
     */
    Page<ProductResponseDto> getAllProducts(ProductCategory category, Pageable pageable);

    /**
     * Busca productos cuyo nombre, descripción o SKU coincidan con la palabra
     * clave.
     *
     * @param keyword  término de búsqueda
     * @param pageable configuración de paginación
     * @return página de productos coincidentes
     */
    Page<ProductResponseDto> searchProducts(String keyword, Pageable pageable);

    /**
     * Ajusta el inventario de un producto sumando o descontando unidades
     * disponibles.
     *
     * @param id             identificador del producto
     * @param stockUpdateDto operación (ADD o REDUCE) y cantidad a ajustar
     * @return producto con el stock actualizado
     */
    ProductResponseDto updateStock(Long id, ProductStockUpdateDto stockUpdateDto);

    /**
     * Obtiene los productos activos cuyo stock sea menor o igual al umbral
     * indicado.
     *
     * @param threshold límite máximo de existencias; si es nulo usa el umbral por
     *                  defecto
     * @return listado de productos con bajo inventario
     */
    List<ProductResponseDto> getLowStockProducts(Integer threshold);

    /**
     * Desactiva lógicamente un producto para retirarlo del catálogo activo.
     *
     * @param id identificador del producto a desactivar
     */
    void deactivateProduct(Long id);
}
