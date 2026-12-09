// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para {@link Product},
// proveyendo búsquedas por SKU único, filtros por categoría/disponibilidad,
// alertas de inventario bajo y búsqueda textual paginada de catálogo activo.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.domain.model.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistencia y consulta de catálogo e inventario para {@link Product}.
 */
@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {

    /**
     * Busca un producto por su código SKU único (normalizado en mayúsculas por la capa de servicio).
     *
     * @param sku código de inventario del producto
     * @return {@link Optional} con el producto encontrado o vacío si no existe
     */
    Optional<Product> findBySku(String sku);

    /**
     * Verifica la existencia previa de un código SKU para garantizar unicidad antes de persistir.
     *
     * @param sku código SKU a comprobar
     * @return {@code true} si ya existe un producto con ese SKU
     */
    boolean existsBySku(String sku);

    /**
     * Lista de forma paginada los productos pertenecientes a una categoría comercial dada.
     *
     * @param category categoría de catálogo ({@link ProductCategory})
     * @param pageable parámetros de paginación y ordenamiento
     * @return página de productos de la categoría solicitada
     */
    Page<Product> findByCategory(ProductCategory category, Pageable pageable);

    /**
     * Recupera productos activos cuyo inventario es igual o inferior al umbral de alerta.
     *
     * @param threshold límite máximo de existencias considerado bajo stock (por defecto 10)
     * @return lista de productos activos que requieren reposición
     */
    List<Product> findByStockQuantityLessThanEqualAndActiveTrue(Integer threshold);

    /**
     * Lista de forma paginada todos los productos activos disponibles en catálogo.
     *
     * @param pageable configuración de página, tamaño y ordenamiento
     * @return página de productos con {@code active = true}
     */
    Page<Product> findByActiveTrue(Pageable pageable);

    /**
     * Realiza una búsqueda textual insensible a mayúsculas sobre productos activos,
     * evaluando coincidencias parciales en {@code name}, {@code sku} y {@code description}.
     *
     * @param keyword  palabra o frase clave a buscar
     * @param pageable parámetros de paginación y ordenamiento
     * @return página de productos activos coincidentes
     */
    @Query("SELECT p FROM Product p WHERE p.active = true AND " +
           "(LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           " LOWER(p.sku) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           " (p.description IS NOT NULL AND LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%'))))")
    Page<Product> searchProducts(@Param("keyword") String keyword, Pageable pageable);
}
