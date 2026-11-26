import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type { ApiResponse, Customer, CustomerRequest, PagedResponse } from '../types'

export const customerService = {
  async getCustomers(page = 0, size = 20): Promise<PagedResponse<Customer>> {
    const response = await api.get<ApiResponse<PagedResponse<Customer>> | PagedResponse<Customer>>('/customers', {
      params: { page, size },
    })
    return unwrapPagedResponse(response.data)
  },

  async getCustomerById(id: number): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>(`/customers/${id}`)
    return unwrapApiResponse(response.data)
  },

  async getMyProfile(): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>('/customers/me')
    return unwrapApiResponse(response.data)
  },

  async getCustomerByEmail(email: string): Promise<Customer> {
    const response = await api.get<ApiResponse<Customer> | Customer>(
      `/customers/email/${encodeURIComponent(email)}`
    )
    return unwrapApiResponse(response.data)
  },

  async createCustomer(customer: CustomerRequest): Promise<Customer> {
    const response = await api.post<ApiResponse<Customer> | Customer>('/customers', customer)
    return unwrapApiResponse(response.data)
  },
}

export default customerService
