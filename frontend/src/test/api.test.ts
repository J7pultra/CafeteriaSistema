/**
 * Pruebas unitarias de los interceptores JWT/Correlation-Id y adaptadores de respuesta de `services/api.ts`.
 */
import { describe, it, expect, beforeEach } from 'vitest'
import api, { extractApiError, unwrapApiResponse, unwrapPagedResponse } from '../services/api'

describe('Axios API Client Interceptors & Adapters', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('attaches Bearer token and X-Correlation-Id in request header', async () => {
    localStorage.setItem('coffee_access_token', 'jwt-test-token-123')

    const config = await (api.interceptors.request as unknown as {
      handlers: Array<{ fulfilled: (cfg: { headers: Record<string, string> }) => { headers: Record<string, string> } }>
    }).handlers[0].fulfilled({ headers: {} })

    expect(config.headers.Authorization).toBe('Bearer jwt-test-token-123')
    expect(config.headers['X-Correlation-Id']).toBeTruthy()
  })

  it('leaves Authorization unchanged if no token is stored while setting X-Correlation-Id', async () => {
    const config = await (api.interceptors.request as unknown as {
      handlers: Array<{ fulfilled: (cfg: { headers: Record<string, string> }) => { headers: Record<string, string> } }>
    }).handlers[0].fulfilled({ headers: {} })

    expect(config.headers.Authorization).toBeUndefined()
    expect(config.headers['X-Correlation-Id']).toBeTruthy()
  })

  it('unwraps ApiResponse<T> and PagedResponse<T> envelopes cleanly', () => {
    const wrappedItem = {
      success: true,
      status: 200,
      message: 'OK',
      data: { id: 7, name: 'Americano' },
      traceId: 'trace-123',
      timestamp: '2026-11-26T10:00:00Z',
    }
    expect(unwrapApiResponse(wrappedItem)).toEqual({ id: 7, name: 'Americano' })

    const wrappedPage = {
      success: true,
      status: 200,
      message: 'Listado',
      data: {
        content: [{ id: 1 }],
        page: 2,
        size: 10,
        totalElements: 25,
        totalPages: 3,
        first: false,
        last: false,
      },
      traceId: 'trace-page',
      timestamp: '2026-11-26T10:00:00Z',
    }
    const paged = unwrapPagedResponse(wrappedPage)
    expect(paged.content).toHaveLength(1)
    expect(paged.page).toBe(2)
    expect(paged.totalElements).toBe(25)
  })

  it('extracts structured ErrorResponse fields including errorCode and traceId', () => {
    const axiosLikeError = {
      response: {
        status: 422,
        data: {
          success: false,
          status: 422,
          error: 'Unprocessable Entity',
          errorCode: 'INSUFFICIENT_STOCK',
          message: 'Stock insuficiente para Espresso',
          traceId: 'trace-err-99',
          timestamp: '2026-11-26T10:00:00Z',
        },
      },
    }

    const parsed = extractApiError(axiosLikeError)
    expect(parsed.message).toBe('Stock insuficiente para Espresso')
    expect(parsed.errorCode).toBe('INSUFFICIENT_STOCK')
    expect(parsed.traceId).toBe('trace-err-99')
    expect(parsed.status).toBe(422)
  })
})
