import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type {
  ApiResponse,
  GuestCheckoutRequest,
  Order,
  OrderCreateRequest,
  OrderStatus,
  PagedResponse,
} from '../types'

const normalizeOrder = (order: Order): Order => ({
  ...order,
  total: Number(order.total ?? order.totalAmount ?? 0),
})

export const orderService = {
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

  async getOrderById(id: number): Promise<Order> {
    const response = await api.get<ApiResponse<Order> | Order>(`/orders/${id}`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  async getOrderByNumber(orderNumber: string): Promise<Order> {
    const response = await api.get<ApiResponse<Order> | Order>(`/orders/number/${orderNumber}`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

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

  async createOrder(orderRequest: OrderCreateRequest): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>('/orders', orderRequest)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  async guestCheckout(request: GuestCheckoutRequest): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>('/orders/checkout', request)
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  async updateOrderStatus(id: number, status: OrderStatus): Promise<Order> {
    const response = await api.patch<ApiResponse<Order> | Order>(`/orders/${id}/status`, { status })
    return normalizeOrder(unwrapApiResponse(response.data))
  },

  async cancelOrder(id: number): Promise<Order> {
    const response = await api.post<ApiResponse<Order> | Order>(`/orders/${id}/cancel`)
    return normalizeOrder(unwrapApiResponse(response.data))
  },
}

export default orderService
