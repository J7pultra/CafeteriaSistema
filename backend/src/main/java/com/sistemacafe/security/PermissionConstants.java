package com.sistemacafe.security;

/**
 * Catálogo centralizado de autoridades/permisos granulares (PBAC) del Sistema Café.
 */
public final class PermissionConstants {

    public static final String PRODUCT_READ = "PRODUCT_READ";
    public static final String PRODUCT_CREATE = "PRODUCT_CREATE";
    public static final String PRODUCT_UPDATE = "PRODUCT_UPDATE";
    public static final String PRODUCT_DELETE = "PRODUCT_DELETE";
    public static final String STOCK_ADJUST = "STOCK_ADJUST";

    public static final String ORDER_READ = "ORDER_READ";
    public static final String ORDER_LIST = "ORDER_LIST";
    public static final String ORDER_CREATE = "ORDER_CREATE";
    public static final String ORDER_STATUS_UPDATE = "ORDER_STATUS_UPDATE";
    public static final String ORDER_CANCEL = "ORDER_CANCEL";

    public static final String CUSTOMER_READ = "CUSTOMER_READ";
    public static final String CUSTOMER_LIST = "CUSTOMER_LIST";
    public static final String CUSTOMER_CREATE = "CUSTOMER_CREATE";
    public static final String CUSTOMER_UPDATE = "CUSTOMER_UPDATE";
    public static final String CUSTOMER_DELETE = "CUSTOMER_DELETE";

    public static final String STAFF_BARISTA_MANAGE = "STAFF_BARISTA_MANAGE";
    public static final String USER_MANAGE = "USER_MANAGE";

    public static final String DASHBOARD_VIEW = "DASHBOARD_VIEW";
    public static final String AUDIT_READ = "AUDIT_READ";
    public static final String AUDIT_WRITE = "AUDIT_WRITE";

    public static final String ORG_STRUCTURE_PUBLIC = "ORG_STRUCTURE_PUBLIC";
    public static final String ORG_STRUCTURE_OPERATION = "ORG_STRUCTURE_OPERATION";
    public static final String ORG_STRUCTURE_ADMIN = "ORG_STRUCTURE_ADMIN";

    private PermissionConstants() {
    }
}
