/**
 * Envoltorio estándar de respuesta exitosa retornado por la API REST de Spring Boot.
 * Incluye trazabilidad distribuida (`traceId`) y marca temporal del servidor.
 */
export interface ApiResponse<T> {
  success: boolean
  status: number
  message: string
  data: T
  meta?: Record<string, unknown>
  traceId: string
  timestamp: string
}

/**
 * Estructura genérica de paginación compatible con `Page<T>` de Spring Data.
 * Soporta tanto `page` (DTO personalizado) como `number` (formato estándar de Spring).
 */
export interface PagedResponse<T> {
  content: T[]
  page: number
  number?: number
  size: number
  totalElements: number
  totalPages: number
  first?: boolean
  last?: boolean
}

/**
 * Contrato de error estructurado emitido por el manejador global de excepciones del backend.
 * Permite mostrar validaciones por campo (`details`), código de negocio y `traceId`.
 */
export interface ApiErrorResponse {
  success: false
  status: number
  error: string
  errorCode?: string
  message: string
  path?: string
  details?: Record<string, string>
  traceId?: string
  timestamp: string
}

/**
 * Representación del usuario autenticado en el cliente, con roles RBAC y permisos PBAC.
 */
export interface User {
  id: number
  username: string
  email: string
  roles: string[]
  permissions?: string[]
}

/**
 * Credenciales de entrada para el flujo de inicio de sesión.
 */
export interface LoginRequest {
  username: string
  password: string
}

/**
 * Datos requeridos para registrar una nueva cuenta en la plataforma.
 */
export interface RegisterRequest {
  username: string
  email: string
  password: string
  roles?: string[]
}

/**
 * Respuesta de autenticación con par de tokens JWT (acceso y refresco), roles y permisos.
 */
export interface AuthResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresInMs?: number
  username: string
  email?: string
  roles: string[]
  permissions?: string[]
}

/**
 * Catálogo de acciones auditables registradas en la bitácora de seguridad e integridad.
 */
export type AuditActionType =
  | 'CREATE'
  | 'UPDATE'
  | 'DELETE'
  | 'STATUS_CHANGE'
  | 'STOCK_ADJUST'
  | 'LOGIN_SUCCESS'
  | 'LOGIN_FAILURE'
  | 'ACCESS_DENIED'
  | 'AI_TOOL_EXECUTION'

/**
 * Registro individual de auditoría con estado previo/posterior en JSON, metadatos HTTP
 * (`ipAddress`, `httpMethod`, `endpoint`, `httpStatus`), puntuación de riesgo y `traceId`.
 */
export interface AuditLogEntry {
  id: number
  timestamp: string
  actorUsername: string
  actorRole?: string
  actionType: AuditActionType
  entityName: string
  entityId?: string
  previousStateJson?: string
  newStateJson?: string
  ipAddress?: string
  userAgent?: string
  httpMethod?: string
  endpoint?: string
  httpStatus?: number
  traceId: string
  riskScore?: number
  details?: string
}

/**
 * Categorías de productos del dominio cafetería (incluye variantes en inglés, español y especialidad).
 */
export type ProductCategory =
  | 'HOT_BEVERAGES'
  | 'COLD_BEVERAGES'
  | 'BAKERY'
  | 'BREAKFAST'
  | 'SNACKS'
  | 'OTHER'
  | 'BEBIDAS_CALIENTES'
  | 'BEBIDAS_FRIAS'
  | 'REPOSTERIA'
  | 'DESAYUNOS'
  | 'OTROS'
  | 'SPECIALTY_BEANS'
  | 'ESPRESSO_SINGLE_ORIGIN'
  | 'COLD_BREW_BLEND'
  | 'DECAF_ORGANIC'
  | 'BARISTA_EQUIPMENT'

/**
 * Niveles de tueste soportados para granos de café de especialidad.
 */
export type RoastLevel =
  | 'LIGHT'
  | 'MEDIUM_LIGHT'
  | 'MEDIUM'
  | 'MEDIUM_DARK'
  | 'DARK'
  | 'CLARO'
  | 'MEDIO_CLARO'
  | 'MEDIO'
  | 'MEDIO_OSCURO'
  | 'OSCURO'

/**
 * Entidad completa de producto del catálogo con atributos sensoriales y de inventario.
 */
export interface Product {
  id: number
  sku: string
  name: string
  description?: string
  category: ProductCategory
  price?: number
  unitPrice?: number
  stockQuantity: number
  imageUrl?: string
  active: boolean
  lowStock?: boolean
  createdAt?: string
  updatedAt?: string
  origin?: string
  altitudeMasl?: number
  processMethod?: string
  roastLevel?: RoastLevel
  flavorNotes?: string
}

/**
 * Carga útil para creación o actualización de productos desde el panel administrativo/barista.
 */
export interface ProductRequest {
  sku?: string
  name: string
  category: ProductCategory
  unitPrice?: number
  price?: number
  stockQuantity: number
  description?: string
  imageUrl?: string
  active: boolean
  origin?: string
  roastLevel?: RoastLevel
}

/**
 * Niveles del programa de fidelidad para clientes de la cafetería.
 */
export type CustomerTier = 'BRONZE' | 'SILVER' | 'GOLD' | 'PLATINUM'

/**
 * Perfil de cliente con nivel de lealtad y saldo de puntos acumulados.
 */
export interface Customer {
  id: number
  firstName: string
  lastName: string
  email: string
  phone?: string
  address?: string
  tier: CustomerTier
  loyaltyPoints: number
  active: boolean
  createdAt?: string
}

/**
 * Carga útil para alta o actualización de un cliente en el módulo de gestión.
 */
export interface CustomerRequest {
  firstName: string
  lastName: string
  email: string
  phone?: string
  tier?: CustomerTier
}

/**
 * Estados del ciclo de vida operativo de una orden en barra/cocina.
 */
export type OrderStatus =
  | 'PENDIENTE'
  | 'CONFIRMADO'
  | 'EN_PREPARACION'
  | 'LISTO'
  | 'ENTREGADO'
  | 'CANCELADO'

/**
 * Métodos de pago aceptados en mostrador y checkout web.
 */
export type PaymentMethod =
  | 'EFECTIVO'
  | 'TARJETA_CREDITO'
  | 'TARJETA_DEBITO'
  | 'TRANSFERENCIA'
  | 'PUNTOS_LEALTAD'

/**
 * Línea de detalle de un pedido con SKU, cantidad, precio unitario y subtotal calculado.
 */
export interface OrderItem {
  id?: number
  productId: number
  productSku: string
  productName: string
  quantity: number
  unitPrice: number
  subtotal: number
}

/**
 * Pedido completo emitido por el backend, con desglose fiscal, descuento y puntos ganados.
 */
export interface Order {
  id: number
  orderNumber: string
  customerId: number
  customerName?: string
  customerTier?: CustomerTier
  items: OrderItem[]
  status: OrderStatus
  paymentMethod: PaymentMethod
  subtotal: number
  discount: number
  tax: number
  total: number
  totalAmount?: number
  loyaltyPointsEarned?: number
  notes?: string
  createdAt: string
}

/**
 * Referencia mínima de producto y cantidad enviada al crear un pedido.
 */
export interface OrderItemRequest {
  productId: number
  quantity: number
}

/**
 * Solicitud autenticada para crear una orden asociada a un cliente existente.
 */
export interface OrderCreateRequest {
  customerId: number
  items: OrderItemRequest[]
  paymentMethod: PaymentMethod
  notes?: string
}

/**
 * Solicitud de compra rápida como invitado sin necesidad de cuenta previa.
 */
export interface GuestCheckoutRequest {
  fullName: string
  email: string
  phone?: string
  paymentMethod: PaymentMethod
  notes?: string
  items: OrderItemRequest[]
}

/**
 * Ítem almacenado en el carrito local del cliente (producto completo + cantidad).
 */
export interface CartItem {
  product: Product
  quantity: number
}

/**
 * Comprobante simulado generado en frontend para previsualización/impresión tras la compra.
 */
export interface SimulatedInvoice {
  invoiceNumber: string
  date: string
  customerName: string
  customerEmail: string
  customerTier: CustomerTier
  items: Array<{
    name: string
    sku: string
    quantity: number
    unitPrice: number
    subtotal: number
  }>
  subtotal: number
  discountPercentage: number
  discountAmount: number
  taxAmount: number
  total: number
  pointsEarned: number
  paymentMethod: PaymentMethod
  notes?: string
}

/**
 * Resumen de rendimiento comercial de un producto dentro del ranking de ventas.
 */
export interface TopProduct {
  productId: number
  name: string
  unitsSold: number
  revenue: number
}

/**
 * Conjunto de métricas agregadas del panel gerencial (ingresos, órdenes activas, stock bajo y segmentos).
 */
export interface DashboardMetrics {
  totalOrders: number
  totalRevenue: number
  totalRevenueWeek?: number
  totalOrdersWeek?: number
  activeOrders: number
  lowStockCount: number
  weeklyNewCustomers: number
  totalCustomers?: number
  ordersByStatus?: Record<string, number>
  customersByTier: Record<CustomerTier, number>
  salesByCategory?: Record<string, number>
  topSellingProducts?: TopProduct[]
  salesByRoastLevel?: Record<string, number>
}

/**
 * Esquema descriptivo de un parámetro requerido u opcional para una habilidad del dominio café.
 */
export interface SkillParameter {
  type: string
  description: string
  required: boolean
  defaultValue?: unknown
}

/**
 * Descriptor de una habilidad especializada ejecutable en el backend (`CoffeeSkillDescriptor`).
 */
export interface CoffeeSkillDescriptor {
  id: string
  name: string
  description: string
  version: string
  parameters: Record<string, SkillParameter>
}

/**
 * Resultado de ejecución de una habilidad especializada con tiempo de cómputo en milisegundos.
 */
export interface SkillExecutionResponse {
  skillId: string
  executionTimeMs: number
  success: boolean
  result: Record<string, unknown>
  error?: string
}

/**
 * Mensaje conversacional del asistente Sommelier AI con trazabilidad de herramienta y nivel de riesgo.
 */
export interface ChatMessage {
  id: string
  sender: 'user' | 'assistant'
  text: string
  timestamp: string
  toolUsed?: string
  toolData?: Record<string, unknown>
  riskLevel?: string
  blockedByShield?: boolean
}
