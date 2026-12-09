import api, { unwrapPagedResponse } from './api'
import type { ApiResponse, AuditActionType, AuditLogEntry, PagedResponse } from '../types'

/** Filtros soportados para consultar la bitácora inmutable de auditoría. */
export interface AuditLogSearchParams {
  actorUsername?: string
  actionType?: AuditActionType | ''
  entityName?: string
  traceId?: string
  from?: string
  to?: string
  page?: number
  size?: number
}

/**
 * Servicio HTTP para consulta multicriterio de eventos de auditoría y trazas IA/PBAC.
 */
export const auditService = {
  /** Obtiene una página de registros de auditoría filtrando por actor, acción, entidad o fechas UTC. */
  async searchAuditLogs(params: AuditLogSearchParams = {}): Promise<PagedResponse<AuditLogEntry>> {
    const query: Record<string, string | number> = {
      page: params.page ?? 0,
      size: params.size ?? 15,
    }
    if (params.actorUsername?.trim()) query.actorUsername = params.actorUsername.trim()
    if (params.actionType) query.actionType = params.actionType
    if (params.entityName?.trim()) query.entityName = params.entityName.trim()
    if (params.traceId?.trim()) query.traceId = params.traceId.trim()
    if (params.from) query.from = new Date(params.from).toISOString()
    if (params.to) query.to = new Date(params.to).toISOString()

    const response = await api.get<ApiResponse<PagedResponse<AuditLogEntry>> | PagedResponse<AuditLogEntry>>(
      '/audit-logs',
      { params: query }
    )
    return unwrapPagedResponse(response.data)
  },
}

export default auditService
