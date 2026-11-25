package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByName(String name);

    boolean existsByName(String name);

    default Optional<Role> findByName(RoleType roleType) {
        return roleType != null ? findByName(roleType.name()) : Optional.empty();
    }

    default boolean existsByName(RoleType roleType) {
        return roleType != null && existsByName(roleType.name());
    }
}
