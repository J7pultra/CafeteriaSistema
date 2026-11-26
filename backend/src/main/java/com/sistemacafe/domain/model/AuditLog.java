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

    @Column(name = "previous_state_json", columnDefinition = "TEXT", updatable = false)
    private String previousStateJson;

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

    @Column(name = "trace_id", length = 64, nullable = false, updatable = false)
    private String traceId;

    @Column(name = "risk_score", updatable = false)
    private Integer riskScore;

    @Column(name = "details", length = 500, updatable = false)
    private String details;

    @PrePersist
    void onCreate() {
        if (this.timestamp == null) {
            this.timestamp = Instant.now();
        }
    }

    @PreUpdate
    void onUpdateAttempt() {
        throw new UnsupportedOperationException("AuditLog es inmutable y no puede modificarse.");
    }

    @PreRemove
    void onDeleteAttempt() {
        throw new UnsupportedOperationException("AuditLog es inmutable y no puede eliminarse.");
    }
}
