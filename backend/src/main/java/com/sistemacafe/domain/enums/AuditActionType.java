// ============================================================================
// Rol arquitectónico: Enumeración de dominio para clasificar la naturaleza
// de los eventos persistidos en la bitácora inmutable `AuditLog` (operaciones
// CRUD/estado de negocio, incidentes de seguridad y acciones de agentes IA).
// ============================================================================
package com.sistemacafe.domain.enums;

/**
 * Tipos de eventos registrados en la bitácora inmutable de auditoría ({@code audit_logs}).
 * <p>
 * Permite filtrar consultas forenses y diferenciar mutaciones transaccionales capturadas
 * por AOP ({@code CREATE}, {@code UPDATE}, {@code DELETE}, {@code STATUS_CHANGE},
 * {@code STOCK_ADJUST}), eventos de autenticación/autorización ({@code LOGIN_SUCCESS},
 * {@code LOGIN_FAILURE}, {@code ACCESS_DENIED}) y ejecuciones de herramientas del
 * ecosistema MCP/IA ({@code AI_TOOL_EXECUTION}).
 */
public enum AuditActionType {
    /** Creación de una nueva entidad de negocio en el sistema. */
    CREATE,
    /** Modificación de atributos de una entidad existente. */
    UPDATE,
    /** Baja lógica o eliminación de un registro del dominio. */
    DELETE,
    /** Transición de estado operativo (por ejemplo, órdenes o habilitación de usuarios). */
    STATUS_CHANGE,
    /** Ajuste manual o transaccional de existencias de inventario. */
    STOCK_ADJUST,
    /** Autenticación exitosa registrada por los listeners de Spring Security. */
    LOGIN_SUCCESS,
    /** Intento fallido de inicio de sesión por credenciales inválidas o cuenta bloqueada. */
    LOGIN_FAILURE,
    /** Denegación de acceso HTTP 403 ante ausencia de permisos granulares PBAC. */
    ACCESS_DENIED,
    /** Invocación de herramienta MCP ejecutada o bloqueada desde el asistente de IA. */
    AI_TOOL_EXECUTION
}
