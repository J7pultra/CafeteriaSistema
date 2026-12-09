// ============================================================================
// Rol arquitectónico: Superclase mapeada JPA (`@MappedSuperclass`) que provee
// trazabilidad temporal, auditoría de usuario creador/modificador y control de
// concurrencia optimista (`@Version`) a las entidades transaccionales.
// ============================================================================
package com.sistemacafe.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Entidad base abstracta de auditoría para el modelo de dominio persistente.
 * <p>
 * Al usar {@link MappedSuperclass} y {@link AuditingEntityListener}, hereda directamente
 * sus columnas a las tablas hijas ({@code users}, {@code customers}, {@code products},
 * {@code orders}) sin generar una tabla propia. Se integra con {@code AuditConfig} y
 * {@code AuditorAwareImpl} para poblar automáticamente fechas y actores en cada
 * inserción o actualización JPA, e incorpora {@link Version} para prevenir pérdidas de
 * actualización ante concurrencia (capturadas en {@code GlobalExceptionHandler} como HTTP 409).
 */
@Getter
@Setter
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class AuditableEntity implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Marca temporal de creación asignada automáticamente al persistir; inmutable tras el alta. */
    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Marca temporal de la última modificación registrada en la entidad. */
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Nombre de usuario resuelto por {@code AuditorAware} en la creación inicial. */
    @CreatedBy
    @Column(name = "created_by", length = 50, updatable = false)
    private String createdBy;

    /** Nombre de usuario responsable de la última actualización persistida. */
    @LastModifiedBy
    @Column(name = "updated_by", length = 50)
    private String updatedBy;

    /** Contador de bloqueo optimista gestionado por Hibernate para detectar escrituras concurrentes. */
    @Version
    @Column(name = "version")
    private Long version;
}
