// ============================================================================
// Rol arquitectónico: Entidad de dominio inmutable (solo inserción) que
// materializa la bitácora forense `audit_logs` para eventos de negocio,
// seguridad PBAC y ejecuciones de herramientas del agente IA/MCP.
// ============================================================================
package com.sistemacafe.domain.model;

import com.sistemacafe.domain.enums.AuditActionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * Registro histórico e inmutable de eventos críticos de negocio, seguridad e IA.
 * <p>
 * Mapeada sobre la tabla {@code audit_logs} con índices en {@code timestamp},
 * {@code actor_username}, {@code action_type}, {@code entity_name} y {@code trace_id}
 * para acelerar búsquedas forenses multicriterio y correlación distribuida.
 * <p>
 * Reglas críticas de integridad:
 * <ul>
 *   <li>Anotada con {@link Immutable} y todas sus columnas con {@code updatable = false}.</li>
 *   <li>Carece de setters públicos (solo {@code @Getter} y {@code @Builder}).</li>
 *   <li>Los callbacks JPA {@link PreUpdate} y {@link PreRemove} bloquean cualquier intento
 *       de alteración o borrado lanzando {@link UnsupportedOperationException}.</li>
 * </ul>
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Immutable
@Entity
@Table(
        name = "audit_logs",
        indexes = {
                @Index(name = "idx_audit_timestamp", columnList = "timestamp"),
                @Index(name = "idx_audit_actor", columnList = "actor_username"),
                @Index(name = "idx_audit_action", columnList = "action_type"),
                @Index(name = "idx_audit_entity", columnList = "entity_name"),
                @Index(name = "idx_audit_trace_id", columnList = "trace_id")
        }
)
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "timestamp", nullable = false, updatable = false)
    private Instant timestamp;

    @Column(name = "actor_username", length = 80, nullable = false, updatable = false)
    private String actorUsername;

    @Column(name = "actor_role", length = 150, updatable = false)
    private String actorRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", length = 40, nullable = false, updatable = false)
    private AuditActionType actionType;

    @Column(name = "entity_name", length = 80, nullable = false, updatable = false)
    private String entityName;

    @Column(name = "entity_id", length = 80, updatable = false)
    private String entityId;

    /** Instantánea JSON sanitizada del estado previo a la operación (cuando aplica). */
    @Column(name = "previous_state_json", columnDefinition = "TEXT", updatable = false)
    private String previousStateJson;

    /** Instantánea JSON sanitizada del estado resultante o payload del evento. */
    @Column(name = "new_state_json", columnDefinition = "TEXT", updatable = false)
    private String newStateJson;

    @Column(name = "ip_address", length = 64, updatable = false)
    private String ipAddress;

    @Column(name = "user_agent", length = 255, updatable = false)
    private String userAgent;

    @Column(name = "http_method", length = 16, updatable = false)
    private String httpMethod;

    @Column(name = "endpoint", length = 255, updatable = false)
    private String endpoint;

    @Column(name = "http_status", updatable = false)
    private Integer httpStatus;

    /** Identificador de traza distribuida (`X-Correlation-Id` / MDC) para cruzar logs y respuestas HTTP. */
    @Column(name = "trace_id", length = 64, nullable = false, updatable = false)
    private String traceId;

    /** Puntaje de riesgo (0-100) reportado principalmente en auditorías de herramientas IA/MCP. */
    @Column(name = "risk_score", updatable = false)
    private Integer riskScore;

    @Column(name = "details", length = 500, updatable = false)
    private String details;

    /**
     * Inicializa la marca temporal UTC de inserción si no fue provista antes de persistir.
     */
    @PrePersist
    void onCreate() {
        if (this.timestamp == null) {
            this.timestamp = Instant.now();
        }
    }

    /**
     * Impide en tiempo de ejecución cualquier actualización JPA sobre un registro de auditoría existente.
     *
     * @throws UnsupportedOperationException siempre que se intente modificar la entidad
     */
    @PreUpdate
    void onUpdateAttempt() {
        throw new UnsupportedOperationException("AuditLog es inmutable y no puede modificarse.");
    }

    /**
     * Impide en tiempo de ejecución la eliminación JPA de registros de auditoría para preservar la evidencia.
     *
     * @throws UnsupportedOperationException siempre que se intente eliminar la entidad
     */
    @PreRemove
    void onDeleteAttempt() {
        throw new UnsupportedOperationException("AuditLog es inmutable y no puede eliminarse.");
    }
}
