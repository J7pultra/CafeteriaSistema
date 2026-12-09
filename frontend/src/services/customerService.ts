import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type { ApiResponse, Customer, CustomerRequest, PagedResponse } from '../types'

/**
 * Servicio HTTP para consultar el directorio de clientes, perfil propio y programa de fidelización.
 */
export const customerService = {
  /** Obtiene el padrón paginado de clientes activos. */
  async getCustomers(page = 0, size = 20): Promise<PagedResponse<Customer>> {
    const response = await api.get<ApiResponse<PagedResponse<Customer>> | PagedResponse<Customer>>('/customers', {
      params: { page, size },
    })
    return unwrapPagedResponse(response.data)
  },

  /** Consulta un cliente específico por ID aplicando verificación Anti-IDOR en backend. */
  async getCustomerById(id: number): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>(`/customers/${id}`)
    return unwrapApiResponse(response.data)
  },

  /** Obtiene o aprovisiona el perfil de fidelidad del cliente autenticado (`/customers/me`). */
  async getMyProfile(): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>('/customers/me')
    return unwrapApiResponse(response.data)
  },

  /** Busca un cliente por correo electrónico codificado en URL. */
  async getCustomerByEmail(email: string): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>(
      `/customers/email/${encodeURIComponent(email)}`
    )
    return unwrapApiResponse(response.data)
  },

  /** Registra un nuevo cliente manualmente desde administración. */
  async createCustomer(customer: CustomerRequest): Promise<Customer> {
    const response = await api.post<ApiResponse<Customer> | Customer>('/customers', customer)
    return unwrapApiResponse(response.data)
  },
}

export default customerService
