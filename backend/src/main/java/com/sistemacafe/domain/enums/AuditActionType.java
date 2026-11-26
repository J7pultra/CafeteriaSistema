package com.sistemacafe.domain.enums;

/**
 * Tipos de eventos registrados en la bitácora inmutable de auditoría.
 */
public enum AuditActionType {
    CREATE,
    UPDATE,
    DELETE,
    STATUS_CHANGE,
    STOCK_ADJUST,
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    ACCESS_DENIED,
    AI_TOOL_EXECUTION
}
