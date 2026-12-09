// ============================================================================
// Rol arquitectónico: Repositorio Spring Data JPA de la bitácora forense
// {@link AuditLog}. Combina operaciones CRUD básicas (en la práctica solo
// inserción y lectura por inmutabilidad de la entidad) con consultas dinámicas
// basadas en JPA Criteria (`JpaSpecificationExecutor`).
// ============================================================================
package com.sistemacafe.domain.repository;

import com.sistemacafe.domain.model.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

/**
 * Repositorio de acceso a datos para registros históricos e inmutables de {@link AuditLog}.
 * <p>
 * Al extender {@link JpaSpecificationExecutor}, permite construir predicados combinados en tiempo
 * de ejecución desde {@code AuditLogServiceImpl} (filtrando por actor, tipo de acción, entidad,
 * {@code traceId} y rango temporal) sin proliferar métodos derivados rígidos.
 */
@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long>, JpaSpecificationExecutor<AuditLog> {
}
