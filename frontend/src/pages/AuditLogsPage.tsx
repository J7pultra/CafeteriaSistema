import React, { useCallback, useEffect, useState } from 'react'
import {
  ShieldAlert,
  Search,
  RefreshCw,
  Filter,
  Eye,
  ChevronLeft,
  ChevronRight,
  Clock,
} from 'lucide-react'
import auditService, { type AuditLogSearchParams } from '../services/auditService'
import { extractApiError } from '../services/api'
import Modal from '../components/common/Modal'
import LoadingSpinner from '../components/common/LoadingSpinner'
import Alert from '../components/common/Alert'
import type { AuditActionType, AuditLogEntry } from '../types'

const ACTION_OPTIONS: { value: AuditActionType | ''; label: string }[] = [
  { value: '', label: 'Todas las acciones' },
  { value: 'CREATE', label: 'Creación (CREATE)' },
  { value: 'UPDATE', label: 'Actualización (UPDATE)' },
  { value: 'DELETE', label: 'Baja / Desactivación (DELETE)' },
  { value: 'STATUS_CHANGE', label: 'Cambio de Estado (STATUS_CHANGE)' },
  { value: 'STOCK_ADJUST', label: 'Ajuste de Stock (STOCK_ADJUST)' },
  { value: 'LOGIN_SUCCESS', label: 'Login Exitoso (LOGIN_SUCCESS)' },
  { value: 'LOGIN_FAILURE', label: 'Login Fallido (LOGIN_FAILURE)' },
  { value: 'ACCESS_DENIED', label: 'Acceso Denegado (ACCESS_DENIED)' },
  { value: 'AI_TOOL_EXECUTION', label: 'Herramienta IA (AI_TOOL_EXECUTION)' },
]

const getActionBadgeClass = (action: AuditActionType): string => {
  switch (action) {
    case 'CREATE':
    case 'LOGIN_SUCCESS':
      return 'badge-green'
    case 'DELETE':
    case 'LOGIN_FAILURE':
    case 'ACCESS_DENIED':
      return 'badge-red'
    case 'AI_TOOL_EXECUTION':
    case 'STATUS_CHANGE':
      return 'badge-blue'
    default:
      return 'badge-gold'
  }
}

const formatJsonSafe = (raw?: string): string => {
  if (!raw) return 'Sin datos registrados'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

export const AuditLogsPage: React.FC = () => {
  const [logs, setLogs] = useState<AuditLogEntry[]>([])
  const [loading, setLoading] = useState(true)
  const [refreshing, setRefreshing] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [selectedLog, setSelectedLog] = useState<AuditLogEntry | null>(null)

  const [page, setPage] = useState(0)
  const [totalPages, setTotalPages] = useState(0)
  const [totalElements, setTotalElements] = useState(0)

  const [filters, setFilters] = useState<AuditLogSearchParams>({
    actorUsername: '',
    actionType: '',
    entityName: '',
    traceId: '',
    from: '',
    to: '',
  })

  const fetchLogs = useCallback(
    async (targetPage: number, isManual = false, activeFilters = filters) => {
      if (isManual) setRefreshing(true)
      else setLoading(true)
      setError(null)
      try {
        const res = await auditService.searchAuditLogs({
          ...activeFilters,
          page: targetPage,
          size: 15,
        })
        setLogs(res.content)
        setPage(res.page)
        setTotalPages(res.totalPages)
        setTotalElements(res.totalElements)
      } catch (err) {
        const parsed = extractApiError(err, 'No se pudo consultar la bitácora de auditoría.')
        setError(parsed.traceId ? `${parsed.message} (Trace ID: ${parsed.traceId})` : parsed.message)
        setLogs([])
      } finally {
        setLoading(false)
        setRefreshing(false)
      }
    },
    [filters]
  )

  useEffect(() => {
    fetchLogs(0)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const handleApplyFilters = (e: React.FormEvent) => {
    e.preventDefault()
    fetchLogs(0, true, filters)
  }

  const handleResetFilters = () => {
    const empty: AuditLogSearchParams = {
      actorUsername: '',
      actionType: '',
      entityName: '',
      traceId: '',
      from: '',
      to: '',
    }
    setFilters(empty)
    fetchLogs(0, true, empty)
  }

  if (loading) {
    return <LoadingSpinner label="Cargando bitácora inmutable de auditoría..." />
  }

  return (
    <div>
      <div className="page-header">
        <div>
          <h1 className="page-title">Visor de Auditoría</h1>
          <p className="page-desc">
            Registro histórico inmutable de operaciones críticas, eventos de seguridad y ejecuciones de IA ({totalElements} eventos).
          </p>
        </div>
        <button
          type="button"
          onClick={() => fetchLogs(page, true)}
          className="btn btn-secondary"
          disabled={refreshing}
          data-testid="refresh-audit-btn"
        >
          <RefreshCw size={16} className={refreshing ? 'spin' : ''} />
          {refreshing ? 'Actualizando...' : 'Actualizar'}
        </button>
      </div>

      {error && <Alert type="error" message={error} onClose={() => setError(null)} />}

      {/* Filters Form */}
      <form
        onSubmit={handleApplyFilters}
        className="card"
        style={{ marginBottom: '24px', padding: '18px 20px' }}
      >
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
            gap: '12px',
            alignItems: 'end',
          }}
        >
          <div className="form-group" style={{ marginBottom: 0 }}>
            <label className="form-label" htmlFor="audit-actor">
              Actor / Usuario
            </label>
            <div style={{ position: 'relative' }}>
              <Search size={15} color="var(--text-muted)" style={{ position: 'absolute', left: '10px', top: '12px' }} />
              <input
                id="audit-actor"
                type="text"
                className="form-input"
                style={{ width: '100%', paddingLeft: '32px' }}
                placeholder="ej. admin"
                value={filters.actorUsername || ''}
                onChange={(e) => setFilters({ ...filters, actorUsername: e.target.value })}
              />
            </div>
          </div>

          <div className="form-group" style={{ marginBottom: 0 }}>
            <label className="form-label" htmlFor="audit-action">
              Tipo de Acción
            </label>
            <select
              id="audit-action"
              className="form-select"
              style={{ width: '100%' }}
              value={filters.actionType || ''}
              onChange={(e) =>
                setFilters({ ...filters, actionType: e.target.value as AuditActionType | '' })
              }
            >
              {ACTION_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div className="form-group" style={{ marginBottom: 0 }}>
            <label className="form-label" htmlFor="audit-entity">
              Entidad
            </label>
            <input
              id="audit-entity"
              type="text"
              className="form-input"
              style={{ width: '100%' }}
              placeholder="Product, Order..."
              value={filters.entityName || ''}
              onChange={(e) => setFilters({ ...filters, entityName: e.target.value })}
            />
          </div>

          <div className="form-group" style={{ marginBottom: 0 }}>
            <label className="form-label" htmlFor="audit-trace">
              Trace ID
            </label>
            <input
              id="audit-trace"
              type="text"
              className="form-input"
              style={{ width: '100%' }}
              placeholder="Correlación HTTP"
              value={filters.traceId || ''}
              onChange={(e) => setFilters({ ...filters, traceId: e.target.value })}
            />
          </div>

          <div className="form-group" style={{ marginBottom: 0 }}>
            <label className="form-label" htmlFor="audit-from">
              Desde
            </label>
            <input
              id="audit-from"
              type="datetime-local"
              className="form-input"
              style={{ width: '100%' }}
              value={filters.from || ''}
              onChange={(e) => setFilters({ ...filters, from: e.target.value })}
            />
          </div>

          <div style={{ display: 'flex', gap: '8px' }}>
            <button type="submit" className="btn btn-primary" style={{ flex: 1 }}>
              <Filter size={15} />
              Filtrar
            </button>
            <button type="button" onClick={handleResetFilters} className="btn btn-secondary">
              Limpiar
            </button>
          </div>
        </div>
      </form>

      {/* Audit Table */}
      <div className="card">
        {logs.length === 0 ? (
          <div style={{ textAlign: 'center', padding: '48px 24px' }}>
            <ShieldAlert size={48} color="var(--accent-gold)" style={{ margin: '0 auto 14px', opacity: 0.55 }} />
            <h3 style={{ color: 'var(--text-primary)', marginBottom: '6px' }}>
              Sin registros para los filtros aplicados
            </h3>
            <p style={{ color: 'var(--text-muted)', fontSize: '0.88rem' }}>
              Cada operación crítica, login, rechazo PBAC y herramienta IA aparecerá aquí automáticamente.
            </p>
          </div>
        ) : (
          <>
            <div className="table-responsive">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Fecha / Hora</th>
                    <th>Actor</th>
                    <th>Acción</th>
                    <th>Entidad</th>
                    <th>Endpoint</th>
                    <th>Trace ID</th>
                    <th>Detalle</th>
                  </tr>
                </thead>
                <tbody>
                  {logs.map((entry) => (
                    <tr key={entry.id}>
                      <td style={{ whiteSpace: 'nowrap', fontSize: '0.78rem' }}>
                        <div style={{ display: 'inline-flex', alignItems: 'center', gap: '5px' }}>
                          <Clock size={12} color="var(--text-muted)" />
                          {new Date(entry.timestamp).toLocaleString()}
                        </div>
                      </td>
                      <td>
                        <div style={{ fontWeight: 600, color: 'var(--text-primary)' }}>
                          {entry.actorUsername}
                        </div>
                        {entry.actorRole && (
                          <div style={{ fontSize: '0.72rem', color: 'var(--text-muted)' }}>
                            {entry.actorRole}
                          </div>
                        )}
                      </td>
                      <td>
                        <span className={`badge ${getActionBadgeClass(entry.actionType)}`}>
                          {entry.actionType}
                        </span>
                        {typeof entry.riskScore === 'number' && (
                          <span
                            className="badge badge-gold"
                            style={{ marginLeft: '6px' }}
                            title="Puntuación de riesgo IA"
                          >
                            Riesgo: {entry.riskScore}
                          </span>
                        )}
                      </td>
                      <td>
                        <span style={{ fontWeight: 600, color: 'var(--text-primary)' }}>
                          {entry.entityName}
                        </span>
                        {entry.entityId && (
                          <span style={{ color: 'var(--text-muted)', marginLeft: '5px' }}>
                            #{entry.entityId}
                          </span>
                        )}
                      </td>
                      <td style={{ fontSize: '0.78rem' }}>
                        {entry.httpMethod && entry.endpoint
                          ? `${entry.httpMethod} ${entry.endpoint}`
                          : entry.details || 'Interno'}
                      </td>
                      <td>
                        <code
                          style={{
                            fontSize: '0.74rem',
                            color: 'var(--accent-gold)',
                            backgroundColor: 'rgba(212, 163, 115, 0.08)',
                            padding: '2px 6px',
                            borderRadius: '4px',
                          }}
                        >
                          {entry.traceId}
                        </code>
                      </td>
                      <td>
                        <button
                          type="button"
                          onClick={() => setSelectedLog(entry)}
                          className="btn btn-secondary btn-sm"
                        >
                          <Eye size={14} />
                          Ver
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            {totalPages > 1 && (
              <div
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'center',
                  marginTop: '18px',
                  paddingTop: '14px',
                  borderTop: '1px solid var(--border-subtle)',
                  flexWrap: 'wrap',
                  gap: '12px',
                }}
              >
                <span style={{ fontSize: '0.84rem', color: 'var(--text-muted)' }}>
                  Página {page + 1} de {totalPages} ({totalElements} registros)
                </span>
                <div style={{ display: 'flex', gap: '8px' }}>
                  <button
                    type="button"
                    disabled={page === 0}
                    onClick={() => fetchLogs(page - 1, true)}
                    className="btn btn-secondary btn-sm"
                  >
                    <ChevronLeft size={15} />
                    Anterior
                  </button>
                  <button
                    type="button"
                    disabled={page + 1 >= totalPages}
                    onClick={() => fetchLogs(page + 1, true)}
                    className="btn btn-secondary btn-sm"
                  >
                    Siguiente
                    <ChevronRight size={15} />
                  </button>
                </div>
              </div>
            )}
          </>
        )}
      </div>

      {/* Audit Detail Modal */}
      <Modal
        isOpen={Boolean(selectedLog)}
        onClose={() => setSelectedLog(null)}
        title={`Evento de Auditoría #${selectedLog?.id ?? ''}`}
      >
        {selectedLog && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: '14px', fontSize: '0.85rem' }}>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '10px' }}>
              <div>
                <span style={{ color: 'var(--text-muted)' }}>Actor:</span>{' '}
                <strong>{selectedLog.actorUsername}</strong>
              </div>
              <div>
                <span style={{ color: 'var(--text-muted)' }}>Acción:</span>{' '}
                <strong>{selectedLog.actionType}</strong>
              </div>
              <div>
                <span style={{ color: 'var(--text-muted)' }}>IP Origen:</span>{' '}
                <strong>{selectedLog.ipAddress || 'N/A'}</strong>
              </div>
              <div>
                <span style={{ color: 'var(--text-muted)' }}>HTTP Status:</span>{' '}
                <strong>{selectedLog.httpStatus ?? 'N/A'}</strong>
              </div>
            </div>

            <div>
              <span style={{ color: 'var(--text-muted)' }}>Trace ID:</span>{' '}
              <code style={{ color: 'var(--accent-gold)' }}>{selectedLog.traceId}</code>
            </div>

            {selectedLog.details && (
              <div>
                <span style={{ color: 'var(--text-muted)' }}>Detalle:</span>{' '}
                <span>{selectedLog.details}</span>
              </div>
            )}

            <div>
              <div style={{ color: 'var(--text-muted)', marginBottom: '6px', fontWeight: 600 }}>
                Estado Previo
              </div>
              <pre
                style={{
                  backgroundColor: 'var(--bg-secondary)',
                  border: '1px solid var(--border-color)',
                  borderRadius: 'var(--radius-sm)',
                  padding: '10px',
                  fontSize: '0.76rem',
                  overflowX: 'auto',
                  maxHeight: '160px',
                }}
              >
                {formatJsonSafe(selectedLog.previousStateJson)}
              </pre>
            </div>

            <div>
              <div style={{ color: 'var(--text-muted)', marginBottom: '6px', fontWeight: 600 }}>
                Nuevo Estado / Payload (Sanitizado)
              </div>
              <pre
                style={{
                  backgroundColor: 'var(--bg-secondary)',
                  border: '1px solid var(--border-color)',
                  borderRadius: 'var(--radius-sm)',
                  padding: '10px',
                  fontSize: '0.76rem',
                  overflowX: 'auto',
                  maxHeight: '180px',
                }}
              >
                {formatJsonSafe(selectedLog.newStateJson)}
              </pre>
            </div>
          </div>
        )}
      </Modal>
    </div>
  )
}

export default AuditLogsPage
