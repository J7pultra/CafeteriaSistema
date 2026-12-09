// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA para {@link User}, optimizado
// con consultas `JOIN FETCH` sobre roles y permisos PBAC para evitar el problema
// N+1 y prevenir `LazyInitializationException` al estar `open-in-view=false`.
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Contrato de persistencia y consulta de cuentas de usuario ({@link User}).
 */
@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    /**
     * Busca un usuario por su nombre de cuenta único.
     *
     * @param username nombre de usuario exacto
     * @return {@link Optional} con el usuario encontrado o vacío si no existe
     */
    Optional<User> findByUsername(String username);

    /**
     * Busca un usuario por su correo electrónico único.
     *
     * @param email correo electrónico de la cuenta
     * @return {@link Optional} con el usuario encontrado o vacío si no existe
     */
    Optional<User> findByEmail(String email);

    /**
     * Verifica si ya existe una cuenta registrada con el nombre de usuario dado.
     *
     * @param username nombre de usuario a validar
     * @return {@code true} si el nombre de usuario ya está ocupado
     */
    boolean existsByUsername(String username);

    /**
     * Verifica si ya existe una cuenta registrada con el correo electrónico dado.
     *
     * @param email correo electrónico a validar
     * @return {@code true} si el correo ya está ocupado
     */
    boolean existsByEmail(String email);

    /**
     * Recupera un usuario por {@code username} precargando en una única consulta SQL
     * sus roles y los permisos asociados a cada rol mediante {@code LEFT JOIN FETCH}.
     *
     * @param username nombre de usuario autenticado
     * @return {@link Optional} con el grafo completo de seguridad hidratado
     */
    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE u.username = :username")
    Optional<User> findByUsernameWithRoles(@Param("username") String username);

    /**
     * Recupera un usuario por {@code email} precargando sus roles y permisos mediante
     * {@code LEFT JOIN FETCH}, habilitando el inicio de sesión con correo electrónico.
     *
     * @param email correo electrónico del usuario
     * @return {@link Optional} con el grafo completo de seguridad hidratado
     */
    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE u.email = :email")
    Optional<User> findByEmailWithRoles(@Param("email") String email);

    /**
     * Lista todos los usuarios que poseen un rol específico, precargando roles y permisos
     * y ordenados desde el registro más reciente ({@code u.id DESC}).
     *
     * @param roleName nombre exacto del rol (por ejemplo {@code ROLE_BARISTA})
     * @return lista de usuarios pertenecientes al rol especificado
     */
    @Query("SELECT DISTINCT u FROM User u JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE r.name = :roleName ORDER BY u.id DESC")
    List<User> findByRoleName(@Param("roleName") String roleName);

    /**
     * Sobrecarga segura por tipos que lista usuarios asociados a un {@link RoleType}.
     *
     * @param roleType enumeración del rol buscado; si es {@code null} retorna lista vacía
     * @return lista de usuarios que poseen el rol indicado
     */
    default List<User> findByRoleName(RoleType roleType) {
        return roleType != null ? findByRoleName(roleType.name()) : List.of();
    }
}
