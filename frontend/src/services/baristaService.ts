import api, { unwrapApiResponse } from './api'
import type { ApiResponse } from '../types'

export interface StaffUser {
  id: number
  username: string
  email: string
  enabled: boolean
  roles: string[]
  createdAt?: string
  updatedAt?: string
}

export interface CreateBaristaRequest {
  username: string
  email: string
  password: string
}

export const baristaService = {
  async listBaristas(): Promise<StaffUser[]> {
    const response = await api.get<ApiResponse<StaffUser[]> | StaffUser[]>('/users/baristas')
    return unwrapApiResponse(response.data)
  },

  async createBarista(data: CreateBaristaRequest): Promise<StaffUser> {
    const response = await api.post<ApiResponse<StaffUser> | StaffUser>('/users/baristas', data)
    return unwrapApiResponse(response.data)
  },

  async updateBaristaStatus(id: number, enabled: boolean): Promise<StaffUser> {
    const response = await api.patch<ApiResponse<StaffUser> | StaffUser>(`/users/${id}/status`, null, {
      params: { enabled },
    })
    return unwrapApiResponse(response.data)
  },
}

export default baristaService
