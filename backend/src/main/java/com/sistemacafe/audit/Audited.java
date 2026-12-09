package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Anotación declarativa a nivel de método que marca operaciones críticas de negocio
 * para su interceptación automática por {@link AuditAspect} y posterior persistencia
 * en la tabla de auditoría {@code audit_logs}.
 *
 * <p>Permite desacoplar la lógica de dominio del registro forense de cambios, especificando
 * únicamente el tipo de acción ({@link AuditActionType}) y la entidad afectada.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {

    /**
     * Acción auditada que representa la operación de negocio ejecutada
     * (por ejemplo {@code CREATE}, {@code UPDATE}, {@code DELETE}, {@code STOCK_ADJUST} o {@code STATUS_CHANGE}).
     *
     * @return tipo de acción de auditoría asociado al método anotado
     */
    AuditActionType action();

    /**
     * Nombre lógico de la entidad afectada (ej. {@code Product}, {@code Order}, {@code Customer}, {@code User}).
     *
     * <p>Este valor también es utilizado por {@link AuditStateResolver} para seleccionar
     * el repositorio adecuado al construir snapshots de estado previo y posterior.
     *
     * @return nombre canónico de la entidad auditada
     */
    String entity();
}
