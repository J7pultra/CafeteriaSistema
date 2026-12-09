import api, { unwrapApiResponse } from './api'
import type { ApiResponse } from '../types'

/** Representación pública de un miembro del personal operativo en plataforma. */
export interface StaffUser {
  id: number
  username: string
  email: string
  enabled: boolean
  roles: string[]
  createdAt?: string
  updatedAt?: string
}

/** Carga de alta para registrar un nuevo barista desde administración. */
export interface CreateBaristaRequest {
  username: string
  email: string
  password: string
}

/**
 * Servicio HTTP para gestión exclusiva de cuentas de baristas (`ROLE_ADMIN`).
 */
export const baristaService = {
  /** Lista todos los usuarios operativos con rol barista. */
  async listBaristas(): Promise<StaffUser[]> {
    const response = await api.get<ApiResponse<StaffUser[]> | StaffUser[]>('/users/baristas')
    return unwrapApiResponse(response.data)
  },

  /** Da de alta una nueva cuenta barista validada en servidor. */
  async createBarista(data: CreateBaristaRequest): Promise<StaffUser> {
    const response = await api.post<ApiResponse<StaffUser> | StaffUser>('/users/baristas', data)
    return unwrapApiResponse(response.data)
  },

  /** Habilita o suspende la cuenta de un barista sin eliminar su historial de auditoría. */
  async updateBaristaStatus(id: number, enabled: boolean): Promise<StaffUser> {
    const response = await api.patch<ApiResponse<StaffUser> | StaffUser>(`/users/${id}/status`, null, {
      params: { enabled },
    })
    return unwrapApiResponse(response.data)
  },
}

export default baristaService
