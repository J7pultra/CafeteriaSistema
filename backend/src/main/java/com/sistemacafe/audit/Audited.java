package com.sistemacafe.audit;

import com.sistemacafe.domain.enums.AuditActionType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marca métodos críticos de servicio para registrar automáticamente su ejecución en {@code audit_logs}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {

    /**
     * Acción auditada que representa la operación de negocio.
     */
    AuditActionType action();

    /**
     * Nombre lógico de la entidad afectada (ej. Product, Order, Customer, User).
     */
    String entity();
}
