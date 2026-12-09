import axios, { type AxiosError, type InternalAxiosRequestConfig } from 'axios'
import type { ApiErrorResponse, ApiResponse, PagedResponse } from '../types'

/** URL base del backend REST configurable por entorno Vite (en producción proxied por Nginx). */
const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api/v1'

/**
 * Genera un identificador único de correlación (`X-Correlation-Id`) de 16 caracteres
 * para trazar una solicitud HTTP desde el navegador hasta Backend y Auditoría.
 */
export const generateCorrelationId = (): string => {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID().replace(/-/g, '').slice(0, 16)
  }
  return `web-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
}

/** Comprueba mediante type guard si el payload sigue el sobre estándar {@link ApiResponse}. */
export const isApiEnvelope = <T>(payload: unknown): payload is ApiResponse<T> => {
  if (!payload || typeof payload !== 'object') return false
  const record = payload as Record<string, unknown>
  return typeof record.success === 'boolean' && 'data' in record && 'status' in record
}

/** Extrae el campo `data` cuando la respuesta viene envuelta en {@link ApiResponse}. */
export const unwrapApiResponse = <T>(payload: ApiResponse<T> | T): T => {
  if (isApiEnvelope<T>(payload)) {
    return payload.data
  }
  return payload
}

/** Normaliza respuestas paginadas de Spring Data asegurando arreglos y metadatos consistentes. */
export const unwrapPagedResponse = <T>(
  payload: ApiResponse<PagedResponse<T>> | PagedResponse<T>
): PagedResponse<T> => {
  const data = unwrapApiResponse<PagedResponse<T>>(payload)
  const pageNumber = data?.page ?? data?.number ?? 0
  return {
    content: Array.isArray(data?.content) ? data.content : [],
    page: pageNumber,
    number: pageNumber,
    size: data?.size ?? 20,
    totalElements: data?.totalElements ?? 0,
    totalPages: data?.totalPages ?? 0,
    first: data?.first ?? pageNumber === 0,
    last: data?.last ?? true,
  }
}

/** Extrae mensaje legible, `errorCode`, `traceId` y detalle de validación desde errores Axios o genéricos. */
export const extractApiError = (
  error: unknown,
  fallbackMessage = 'Ocurrió un error al comunicarse con el servidor.'
): { message: string; errorCode?: string; traceId?: string; status?: number; details?: Record<string, string> } => {
  const axiosErr = error as AxiosError<ApiErrorResponse> | undefined
  const data = axiosErr?.response?.data
  if (data && typeof data === 'object' && 'message' in data) {
    return {
      message: data.message || fallbackMessage,
      errorCode: data.errorCode,
      traceId: data.traceId,
      status: data.status ?? axiosErr?.response?.status,
      details: data.details,
    }
  }
  if (error instanceof Error && error.message) {
    return { message: error.message }
  }
  return { message: fallbackMessage }
}

/** Instancia Axios compartida para consumir endpoints REST del backend Java. */
export const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
  timeout: 15000,
})

// Estado de sincronización para evitar múltiples refresh simultáneos ante ráfagas HTTP 401
let isRefreshing = false
let failedQueue: Array<{
  resolve: (value?: unknown) => void
  reject: (reason?: unknown) => void
}> = []

/** Resuelve o rechaza las peticiones encoladas una vez concluido el ciclo de refresh token. */
const processQueue = (error: Error | null) => {
  failedQueue.forEach((prom) => {
    if (error) {
      prom.reject(error)
    } else {
      prom.resolve()
    }
  })
  failedQueue = []
}

// Interceptor de salida: adjunta token Bearer JWT y cabecera X-Correlation-Id
api.interceptors.request.use(
  (config: InternalAxiosRequestConfig) => {
    const token = localStorage.getItem('coffee_access_token')
    if (token && config.headers) {
      config.headers.Authorization = `Bearer ${token}`
    }
    if (config.headers && !config.headers['X-Correlation-Id']) {
      config.headers['X-Correlation-Id'] = generateCorrelationId()
    }
    return config
  },
  (error) => Promise.reject(error)
)

// Interceptor de respuesta: ante HTTP 401 renueva Access Token y reintenta peticiones en cola
api.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const originalRequest = error.config as InternalAxiosRequestConfig & { _retry?: boolean }

    if (error.response?.status === 401 && originalRequest && !originalRequest._retry) {
      if (originalRequest.url?.includes('/auth/login') || originalRequest.url?.includes('/auth/refresh')) {
        return Promise.reject(error)
      }

      if (isRefreshing) {
        return new Promise((resolve, reject) => {
          failedQueue.push({ resolve, reject })
        })
          .then(() => api(originalRequest))
          .catch((err) => Promise.reject(err))
      }

      originalRequest._retry = true
      isRefreshing = true

      const refreshToken = localStorage.getItem('coffee_refresh_token')
      if (!refreshToken) {
        localStorage.removeItem('coffee_access_token')
        localStorage.removeItem('coffee_refresh_token')
        localStorage.removeItem('coffee_user')
        window.dispatchEvent(new Event('auth:logout'))
        return Promise.reject(error)
      }

      try {
        const response = await axios.post(`${API_BASE_URL}/auth/refresh`, {
          refreshToken,
        })
        const authData = unwrapApiResponse<{ accessToken: string; refreshToken?: string }>(response.data)
        const { accessToken, refreshToken: newRefreshToken } = authData
        localStorage.setItem('coffee_access_token', accessToken)
        if (newRefreshToken) {
          localStorage.setItem('coffee_refresh_token', newRefreshToken)
        }

        if (originalRequest.headers) {
          originalRequest.headers.Authorization = `Bearer ${accessToken}`
        }

        processQueue(null)
        return api(originalRequest)
      } catch (refreshError) {
        processQueue(refreshError as Error)
        localStorage.removeItem('coffee_access_token')
        localStorage.removeItem('coffee_refresh_token')
        localStorage.removeItem('coffee_user')
        window.dispatchEvent(new Event('auth:logout'))
        return Promise.reject(refreshError)
      } finally {
        isRefreshing = false
      }
    }

    return Promise.reject(error)
  }
)

export default api
