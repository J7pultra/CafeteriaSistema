// Standard API Envelope Types
export interface ApiResponse<T> {
  success: boolean
  status: number
  message: string
  data: T
  meta?: Record<string, unknown>
  traceId: string
  timestamp: string
}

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

// Auth Types
export interface User {
  id: number
  username: string
  email: string
  roles: string[]
  permissions?: string[]
}

export interface LoginRequest {
  username: string
  password: string
}

export interface RegisterRequest {
  username: string
  email: string
  password: string
  roles?: string[]
}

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

// Audit Types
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

// Product Types - Cafeteria Domain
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

// Customer Types
export type CustomerTier = 'BRONZE' | 'SILVER' | 'GOLD' | 'PLATINUM'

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

export interface CustomerRequest {
  firstName: string
  lastName: string
  email: string
  phone?: string
  tier?: CustomerTier
}

// Order Types
export type OrderStatus =
  | 'PENDIENTE'
  | 'CONFIRMADO'
  | 'EN_PREPARACION'
  | 'LISTO'
  | 'ENTREGADO'
  | 'CANCELADO'

export type PaymentMethod =
  | 'EFECTIVO'
  | 'TARJETA_CREDITO'
  | 'TARJETA_DEBITO'
  | 'TRANSFERENCIA'
  | 'PUNTOS_LEALTAD'

export interface OrderItem {
  id?: number
  productId: number
  productSku: string
  productName: string
  quantity: number
  unitPrice: number
  subtotal: number
}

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

export interface OrderItemRequest {
  productId: number
  quantity: number
}

export interface OrderCreateRequest {
  customerId: number
  items: OrderItemRequest[]
  paymentMethod: PaymentMethod
  notes?: string
}

export interface GuestCheckoutRequest {
  fullName: string
  email: string
  phone?: string
  paymentMethod: PaymentMethod
  notes?: string
  items: OrderItemRequest[]
}

// Cart & Simulated Billing Types
export interface CartItem {
  product: Product
  quantity: number
}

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

// Dashboard Analytics Types
export interface TopProduct {
  productId: number
  name: string
  unitsSold: number
  revenue: number
}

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

// Coffee Skills Types
export interface SkillParameter {
  type: string
  description: string
  required: boolean
  defaultValue?: unknown
}

export interface CoffeeSkillDescriptor {
  id: string
  name: string
  description: string
  version: string
  parameters: Record<string, SkillParameter>
}

export interface SkillExecutionResponse {
  skillId: string
  executionTimeMs: number
  success: boolean
  result: Record<string, unknown>
  error?: string
}

// Chatbot AI Message Types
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
