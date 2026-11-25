package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE u.username = :username")
    Optional<User> findByUsernameWithRoles(@Param("username") String username);

    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE u.email = :email")
    Optional<User> findByEmailWithRoles(@Param("email") String email);

    @Query("SELECT DISTINCT u FROM User u JOIN FETCH u.roles r LEFT JOIN FETCH r.permissions WHERE r.name = :roleName ORDER BY u.id DESC")
    List<User> findByRoleName(@Param("roleName") String roleName);

    default List<User> findByRoleName(RoleType roleType) {
        return roleType != null ? findByRoleName(roleType.name()) : List.of();
    }
}
