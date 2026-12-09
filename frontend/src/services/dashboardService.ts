import api, { unwrapApiResponse } from './api'
import type { ApiResponse, DashboardMetrics } from '../types'

/**
 * Servicio HTTP para obtener los KPIs ejecutivos y desgloses analíticos del Dashboard.
 */
export const dashboardService = {
  /** Recupera las métricas consolidadas (ingresos, pedidos activos, top productos y clientes). */
  async getMetrics(): Promise<DashboardMetrics> {
    const response = await api.get<ApiResponse<DashboardMetrics> | DashboardMetrics>('/dashboard/metrics')
    return unwrapApiResponse(response.data)
  },
}

export default dashboardService
