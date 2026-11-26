import api, { unwrapApiResponse } from './api'
import type { ApiResponse, DashboardMetrics } from '../types'

export const dashboardService = {
  async getMetrics(): Promise<DashboardMetrics> {
    const response = await api.get<ApiResponse<DashboardMetrics> | DashboardMetrics>('/dashboard/metrics')
    return unwrapApiResponse(response.data)
  },
}

export default dashboardService
