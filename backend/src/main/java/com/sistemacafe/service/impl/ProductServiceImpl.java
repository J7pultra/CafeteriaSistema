package com.sistemacafe.service.impl;

import com.sistemacafe.audit.Audited;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.domain.model.Product;
import com.sistemacafe.domain.repository.ProductRepository;
import com.sistemacafe.dto.ProductRequestDto;
import com.sistemacafe.dto.ProductResponseDto;
import com.sistemacafe.dto.ProductStockUpdateDto;
import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.InsufficientStockException;
import com.sistemacafe.exception.ResourceNotFoundException;
import com.sistemacafe.mapper.ProductMapper;
import com.sistemacafe.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Implementación de {@link ProductService} con soporte de caché y validaciones de SKU e inventario.
 */
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    /** Umbral por defecto de existencias para considerar un producto en estado crítico. */
    private static final int DEFAULT_LOW_STOCK_THRESHOLD = 10;
    /** Prefijo corporativo para SKUs autogenerados cuando el usuario no proporciona uno. */
    private static final String SKU_PREFIX = "PRD-";

    private final ProductRepository productRepository;
    private final ProductMapper productMapper;

    /**
     * Crea un producto nuevo validando/autogenerando el SKU y purgando cachés de listado, stock bajo y métricas.
     *
     * @param requestDto datos comerciales e iniciales del producto.
     * @return DTO del producto recién persistido.
     */
    @Override
    @Transactional
    @Audited(action = AuditActionType.CREATE, entity = "Product")
    @Caching(evict = {
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public ProductResponseDto createProduct(ProductRequestDto requestDto) {
        // Garantizar un SKU único normalizado en mayúsculas antes del mapeo
        requestDto.setSku(resolveSkuForCreation(requestDto.getSku()));
        Product product = productMapper.toEntity(requestDto);
        Product saved = productRepository.save(product);
        return productMapper.toResponseDto(saved);
    }

    /**
     * Actualiza un producto existente comprobando unicidad de SKU e invalidando su caché individual y listados.
     *
     * @param id         identificador del producto a modificar.
     * @param requestDto nuevos valores de catálogo e inventario.
     * @return DTO actualizado tras guardar en base de datos.
     */
    @Override
    @Transactional
    @Audited(action = AuditActionType.UPDATE, entity = "Product")
    @Caching(evict = {
            @CacheEvict(value = "product_detail", key = "'id:' + #id"),
            @CacheEvict(value = "product_detail", key = "#requestDto.sku != null ? 'sku:' + #requestDto.sku.toUpperCase().trim() : ''"),
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public ProductResponseDto updateProduct(Long id, ProductRequestDto requestDto) {
        Product product = findProductOrThrow(id);
        validateSkuUniquenessOnUpdate(product, requestDto.getSku());

        productMapper.updateEntityFromDto(product, requestDto);
        Product updated = productRepository.save(product);
        return productMapper.toResponseDto(updated);
    }

    /** Consulta un producto por ID utilizando la caché distribuida {@code product_detail}. */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "product_detail", key = "'id:' + #id")
    public ProductResponseDto getProductById(Long id) {
        return productMapper.toResponseDto(findProductOrThrow(id));
    }

    /** Consulta un producto por SKU normalizado utilizando la caché distribuida {@code product_detail}. */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "product_detail", key = "'sku:' + #sku.toUpperCase().trim()")
    public ProductResponseDto getProductBySku(String sku) {
        String normalizedSku = sku.toUpperCase().trim();
        return productRepository.findBySku(normalizedSku)
                .map(productMapper::toResponseDto)
                .orElseThrow(() -> new ResourceNotFoundException("Producto", "sku", sku));
    }

    /** Lista productos paginados, filtrando por categoría si se indica o solo los activos por defecto. */
    @Override
    @Transactional(readOnly = true)
    public Page<ProductResponseDto> getAllProducts(ProductCategory category, Pageable pageable) {
        Page<Product> page = category != null
                ? productRepository.findByCategory(category, pageable)
                : productRepository.findByActiveTrue(pageable);
        return page.map(productMapper::toResponseDto);
    }

    /** Busca productos activos por coincidencia de texto en nombre, descripción o SKU. */
    @Override
    @Transactional(readOnly = true)
    public Page<ProductResponseDto> searchProducts(String keyword, Pageable pageable) {
        return productRepository.searchProducts(keyword, pageable)
                .map(productMapper::toResponseDto);
    }

    /**
     * Ajusta el inventario del producto (ADD o REDUCE), auditando la operación e invalidando cachés dependientes.
     *
     * @param id             identificador del producto.
     * @param stockUpdateDto operación y cantidad a sumar o descontar.
     * @return producto con existencias actualizadas.
     */
    @Override
    @Transactional
    @Audited(action = AuditActionType.STOCK_ADJUST, entity = "Product")
    @Caching(evict = {
            @CacheEvict(value = "product_detail", key = "'id:' + #id"),
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public ProductResponseDto updateStock(Long id, ProductStockUpdateDto stockUpdateDto) {
        Product product = findProductOrThrow(id);
        applyStockOperation(product, stockUpdateDto);
        Product saved = productRepository.save(product);
        return productMapper.toResponseDto(saved);
    }

    /** Devuelve productos activos cuyo stock sea menor o igual al umbral indicado (10 por defecto), con caché. */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "low_stock_products", key = "#threshold != null ? #threshold : 10")
    public List<ProductResponseDto> getLowStockProducts(Integer threshold) {
        int effectiveThreshold = threshold != null ? threshold : DEFAULT_LOW_STOCK_THRESHOLD;
        return productRepository.findByStockQuantityLessThanEqualAndActiveTrue(effectiveThreshold)
                .stream()
                .map(productMapper::toResponseDto)
                .collect(Collectors.toList());
    }

    /** Realiza borrado lógico del producto (`active = false`) y limpia cachés asociadas. */
    @Override
    @Transactional
    @Audited(action = AuditActionType.DELETE, entity = "Product")
    @Caching(evict = {
            @CacheEvict(value = "product_detail", key = "'id:' + #id"),
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public void deactivateProduct(Long id) {
        Product product = findProductOrThrow(id);
        product.setActive(false);
        productRepository.save(product);
    }

    /** Recupera el producto por ID o lanza {@link ResourceNotFoundException}. */
    private Product findProductOrThrow(Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Producto", "id", id));
    }

    /** Valida unicidad del SKU recibido o genera uno irrepetible si viene vacío. */
    private String resolveSkuForCreation(String rawSku) {
        if (rawSku == null || rawSku.isBlank()) {
            return generateUniqueSku();
        }
        String normalizedSku = rawSku.toUpperCase().trim();
        if (productRepository.existsBySku(normalizedSku)) {
            throw new DuplicateResourceException("Ya existe un producto registrado con el SKU: " + normalizedSku);
        }
        return normalizedSku;
    }

    /** Bucle de respaldo para evitar colisiones de SKU aleatorio en base de datos. */
    private String generateUniqueSku() {
        String candidate = buildRandomSku();
        while (productRepository.existsBySku(candidate)) {
            candidate = buildRandomSku();
        }
        return candidate;
    }

    /** Construye un SKU aleatorio con prefijo {@code PRD-} y 8 caracteres hexadecimales. */
    private String buildRandomSku() {
        return SKU_PREFIX + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    /** Comprueba que un cambio de SKU en actualización no colisione con otro producto existente. */
    private void validateSkuUniquenessOnUpdate(Product product, String rawSku) {
        if (rawSku == null || rawSku.isBlank()) {
            return;
        }
        String normalizedSku = rawSku.toUpperCase().trim();
        if (!product.getSku().equalsIgnoreCase(normalizedSku) && productRepository.existsBySku(normalizedSku)) {
            throw new DuplicateResourceException(
                    "El SKU " + normalizedSku + " ya pertenece a otro producto en catálogo.");
        }
    }

    /** Ejecuta incremento o descuento de stock verificando disponibilidad antes de restar. */
    private void applyStockOperation(Product product, ProductStockUpdateDto stockUpdateDto) {
        if (stockUpdateDto.getOperation() == ProductStockUpdateDto.StockOperation.ADD) {
            product.addStock(stockUpdateDto.getQuantity());
            return;
        }
        if (stockUpdateDto.getOperation() == ProductStockUpdateDto.StockOperation.REDUCE) {
            if (product.getStockQuantity() < stockUpdateDto.getQuantity()) {
                throw new InsufficientStockException(
                        product.getName(), product.getStockQuantity(), stockUpdateDto.getQuantity());
            }
            product.reduceStock(stockUpdateDto.getQuantity());
        }
    }
}
