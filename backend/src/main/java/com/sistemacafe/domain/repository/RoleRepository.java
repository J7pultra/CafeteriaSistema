// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para {@link Role}, que combina
// consultas por nombre extensible tipo {@code String} con adaptadores {@code default}
// tipados con {@link RoleType} para mantener seguridad de tipos en los servicios.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Contrato de persistencia y resolución de roles de seguridad ({@link Role}).
 */
@Repository
public interface RoleRepository extends JpaRepository<Role, Long> {

    /**
     * Busca un rol por su nombre único almacenado en base de datos.
     *
     * @param name nombre del rol (por ejemplo {@code ROLE_ADMIN})
     * @return {@link Optional} con el rol encontrado o vacío si no existe
     */
    Optional<Role> findByName(String name);

    /**
     * Verifica si existe un rol persistido con el nombre indicado.
     *
     * @param name nombre del rol a validar
     * @return {@code true} si el rol ya existe en la tabla {@code roles}
     */
    boolean existsByName(String name);

    /**
     * Sobrecarga segura por tipos que delega en {@link #findByName(String)} usando {@link RoleType}.
     *
     * @param roleType enumeración del rol base buscado; si es {@code null} devuelve vacío
     * @return {@link Optional} con el rol correspondiente o vacío si {@code roleType} es nulo
     */
    default Optional<Role> findByName(RoleType roleType) {
        return roleType != null ? findByName(roleType.name()) : Optional.empty();
    }

    /**
     * Sobrecarga segura por tipos que comprueba la existencia de un rol base {@link RoleType}.
     *
     * @param roleType enumeración del rol a verificar
     * @return {@code true} si {@code roleType} no es nulo y existe en base de datos
     */
    default boolean existsByName(RoleType roleType) {
        return roleType != null && existsByName(roleType.name());
    }
}
