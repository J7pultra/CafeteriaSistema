package com.sistemacafe.security;

/**
 * Catálogo centralizado de constantes de autoridades y permisos granulares basados en políticas
 * (PBAC - Permission-Based Access Control) del Sistema Café.
 *
 * <p>Estas constantes son referenciadas tanto en la siembra inicial de {@code DataInitializer}
 * como en las anotaciones {@code @PreAuthorize("hasAuthority(...)")} de los controladores REST
 * y en las validaciones anti-IDOR mediante {@link AuthenticatedAccessHelper}.
 */
public final class PermissionConstants {

    /** Permite consultar el catálogo de productos y su detalle individual. */
    public static final String PRODUCT_READ = "PRODUCT_READ";

    /** Permite registrar nuevos productos en el catálogo. */
    public static final String PRODUCT_CREATE = "PRODUCT_CREATE";

    /** Permite modificar atributos de productos existentes. */
    public static final String PRODUCT_UPDATE = "PRODUCT_UPDATE";

    /** Permite desactivar (borrado lógico) productos del catálogo. */
    public static final String PRODUCT_DELETE = "PRODUCT_DELETE";

    /** Permite consultar alertas de stock bajo y ajustar existencias en inventario. */
    public static final String STOCK_ADJUST = "STOCK_ADJUST";

    /** Permite consultar órdenes propias o generales según alcance anti-IDOR. */
    public static final String ORDER_READ = "ORDER_READ";

    /** Autoridad transversal de staff para listar y consultar órdenes de cualquier cliente. */
    public static final String ORDER_LIST = "ORDER_LIST";

    /** Permite crear órdenes y ejecutar el flujo de checkout. */
    public static final String ORDER_CREATE = "ORDER_CREATE";

    /** Permite avanzar o actualizar el estado operativo de una orden (ej. PREPARING, READY, DELIVERED). */
    public static final String ORDER_STATUS_UPDATE = "ORDER_STATUS_UPDATE";

    /** Permite cancelar órdenes activas restituyendo inventario y puntos cuando corresponda. */
    public static final String ORDER_CANCEL = "ORDER_CANCEL";

    /** Permite consultar perfil de cliente (sujeto a propiedad anti-IDOR si no tiene {@code CUSTOMER_LIST}). */
    public static final String CUSTOMER_READ = "CUSTOMER_READ";

    /** Autoridad transversal de staff para listar, buscar y consultar cualquier perfil de cliente. */
    public static final String CUSTOMER_LIST = "CUSTOMER_LIST";

    /** Permite dar de alta nuevos clientes desde mostrador o administración. */
    public static final String CUSTOMER_CREATE = "CUSTOMER_CREATE";

    /** Permite actualizar datos de clientes existentes. */
    public static final String CUSTOMER_UPDATE = "CUSTOMER_UPDATE";

    /** Permite desactivar cuentas de clientes en el sistema. */
    public static final String CUSTOMER_DELETE = "CUSTOMER_DELETE";

    /** Permite listar cuentas operativas de baristas y crear nuevos baristas. */
    public static final String STAFF_BARISTA_MANAGE = "STAFF_BARISTA_MANAGE";

    /** Permite activar o suspender cuentas de usuario operativas. */
    public static final String USER_MANAGE = "USER_MANAGE";

    /** Permite acceder al panel ejecutivo de métricas y analítica del negocio. */
    public static final String DASHBOARD_VIEW = "DASHBOARD_VIEW";

    /** Permite consultar y filtrar la bitácora inmutable de auditoría del sistema. */
    public static final String AUDIT_READ = "AUDIT_READ";

    /** Permite registrar eventos de auditoría externos, incluyendo acciones del agente IA. */
    public static final String AUDIT_WRITE = "AUDIT_WRITE";

    /** Permite consultar la vista pública de la estructura organizacional. */
    public static final String ORG_STRUCTURE_PUBLIC = "ORG_STRUCTURE_PUBLIC";

    /** Permite consultar la vista operativa interna del organigrama. */
    public static final String ORG_STRUCTURE_OPERATION = "ORG_STRUCTURE_OPERATION";

    /** Permite consultar la vista administrativa completa de estructura organizacional. */
    public static final String ORG_STRUCTURE_ADMIN = "ORG_STRUCTURE_ADMIN";

    /**
     * Constructor privado para evitar instanciación de la clase de constantes.
     */
    private PermissionConstants() {
    }
}
