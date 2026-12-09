// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para {@link Permission},
// utilizado principalmente durante el bootstrap de permisos granulares PBAC en
// {@code DataInitializer} y verificación de autoridades existentes.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.model.Permission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistencia y búsqueda por nombre para la entidad {@link Permission}.
 */
@Repository
public interface PermissionRepository extends JpaRepository<Permission, Long> {

    /**
     * Busca un permiso granular por su identificador nominal único (ej. {@code PRODUCT_READ}).
     *
     * @param name nombre exacto del permiso
     * @return {@link Optional} con el permiso encontrado o vacío si no existe
     */
    Optional<Permission> findByName(String name);

    /**
     * Recupera en lote todos los permisos cuyos nombres pertenezcan a la colección dada.
     *
     * @param names colección de nombres de permisos a resolver
     * @return lista de entidades {@link Permission} coincidentes
     */
    List<Permission> findByNameIn(Collection<String> names);

    /**
     * Comprueba si ya existe un permiso registrado con el nombre especificado.
     *
     * @param name nombre único del permiso
     * @return {@code true} si el permiso está persistido en base de datos
     */
    boolean existsByName(String name);
}
