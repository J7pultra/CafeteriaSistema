import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type {
  ApiResponse,
  GuestCheckoutRequest,
  Order,
  OrderCreateRequest,
  OrderStatus,
  PagedResponse,
} from '../types'

/** Normaliza el campo numérico `total` manteniendo compatibilidad con `totalAmount`. */
const normalizeOrder = (order: Order): Order => ({
  ...order,
  total: Number(order.total ?? order.totalAmount ?? 0),
})

/**
 * Servicio HTTP para ciclo de vida de órdenes, historial de cliente, checkout y cambios de estado.
 */
export const orderService = {
  /** Lista pedidos paginados para personal de barra y administración. */
  async getOrders(page = 0, size = 20): Promise<PagedResponse<Order>> {
    const response = await api.get<ApiResponse<PagedResponse<Order>> | PagedResponse<Order>>('/orders', {
      params: { page, size },
    })
    const paged = unwrapPagedResponse(response.data)
    return {
      ...paged,
      content: paged.content.map(normalizeOrder),
    }
  },

  /** Obtiene detalle de una orden por ID validando permisos de titularidad o staff. */
  async getOrderById(id: number): Promise<Order> {
    const response = await api.get<ApiResponse<Order> | Order>(`/orders/${id}`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  /** Rastrea una orden específica usando su código público `ORD-...`. */
  async getOrderByNumber(orderNumber: string): Promise<Order> {
    const response = await api.get<ApiResponse<Order> | Order>(`/orders/number/${orderNumber}`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  /** Obtiene exclusivamente los pedidos del cliente autenticado (`/orders/my-orders`). */
  async getMyOrders(page = 0, size = 20): Promise<PagedResponse<Order>> {
    const response = await api.get<ApiResponse<PagedResponse<Order>> | PagedResponse<Order>>(
      '/orders/my-orders',
      { params: { page, size } }
    )
    const paged = unwrapPagedResponse(response.data)
    return {
      ...paged,
      content: paged.content.map(normalizeOrder),
    }
  },

  /** Lista órdenes asociadas a un ID de cliente concreto. */
  async getOrdersByCustomer(customerId: number, page = 0, size = 20): Promise<PagedResponse<Order>> {
    const response = await api.get<ApiResponse<PagedResponse<Order>> | PagedResponse<Order>>(
      `/orders/customer/${customerId}`,
      { params: { page, size } }
    )
    const paged = unwrapPagedResponse(response.data)
    return {
      ...paged,
      content: paged.content.map(normalizeOrder),
    }
  },

  /** Crea una orden nueva vinculada a un cliente registrado. */
  async createOrder(orderRequest: OrderCreateRequest): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>('/orders', orderRequest)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  /** Procesa checkout directo de visitante sin cuenta previa en `/orders/checkout`. */
  async guestCheckout(request: GuestCheckoutRequest): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>('/orders/checkout', request)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  /** Avanza el estado operativo de la orden (ej. `EN_PREPARACION`, `LISTO`, `ENTREGADO`). */
  async updateOrderStatus(id: number, status: OrderStatus): Promise<Order> {
    const response = await api.patch<ApiResponse<Order> | Order>(`/orders/${id}/status`, { status })
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  /** Cancela una orden activa y solicita reversión automática de stock. */
  async cancelOrder(id: number): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>(`/orders/${id}/cancel`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },
}

export default orderService
