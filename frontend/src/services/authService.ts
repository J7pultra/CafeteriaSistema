import api, { unwrapApiResponse } from './api'
import type { ApiResponse, AuthResponse, LoginRequest, RegisterRequest, User } from '../types'

/** Claves legacy y de visitante usadas en localStorage antes de autenticar sesión. */
const GUEST_CART_KEY = 'coffee_cart:guest'
const LEGACY_CART_KEY = 'coffee_cart'

/** Lee un arreglo de ítems de carrito desde localStorage tolerando JSON corrupto. */
const readCartArray = (key: string): Array<{ product: { id: number; stockQuantity?: number }; quantity: number }> => {
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
}

/**
 * Transfiere el carrito de visitante al espacio del cliente recién autenticado (o lo descarta si es staff),
 * combinando cantidades respetando el stock disponible del producto.
 */
const transferGuestCartOnAuth = (username: string, roles: string[], isNewRegister: boolean) => {
  const isStaff = roles.includes('ROLE_ADMIN') || roles.includes('ROLE_BARISTA')
  const guestItems = readCartArray(GUEST_CART_KEY)
  localStorage.removeItem(GUEST_CART_KEY)
  localStorage.removeItem(LEGACY_CART_KEY)

  const userKey = `coffee_cart:${username}`

  if (isStaff) {
    return
  }

  if (isNewRegister) {
    if (guestItems.length > 0) {
      localStorage.setItem(userKey, JSON.stringify(guestItems))
    } else {
      localStorage.removeItem(userKey)
    }
    return
  }

  if (guestItems.length > 0) {
    const existing = readCartArray(userKey)
    const merged = [...existing]
    for (const gItem of guestItems) {
      const idx = merged.findIndex((m) => m.product?.id === gItem.product?.id)
      if (idx > -1) {
        const maxStock = merged[idx].product?.stockQuantity || 50
        merged[idx] = {
          ...merged[idx],
          quantity: Math.min(merged[idx].quantity + gItem.quantity, maxStock),
        }
      } else {
        merged.push(gItem)
      }
    }
    localStorage.setItem(userKey, JSON.stringify(merged))
  }
}

/**
 * Servicio de autenticación, gestión de sesión JWT y helpers RBAC/PBAC en frontend.
 */
export const authService = {
  /** Autentica credenciales contra `/auth/login`, persiste tokens/perfil y dispara evento `auth:login`. */
  async login(credentials: LoginRequest): Promise<AuthResponse> {
    const response = await api.post<ApiResponse<AuthResponse> | AuthResponse>('/auth/login', {
      usernameOrEmail: credentials.username,
      username: credentials.username,
      password: credentials.password,
    })
    const authData = unwrapApiResponse(response.data)
    const { accessToken, refreshToken, username, roles, permissions, email } = authData
    localStorage.setItem('coffee_access_token', accessToken)
    localStorage.setItem('coffee_refresh_token', refreshToken)
    localStorage.setItem(
      'coffee_user',
      JSON.stringify({
        username,
        roles: roles || [],
        permissions: permissions || [],
        email: email || `${username}@sistemacafe.com`,
      })
    )
    transferGuestCartOnAuth(username, roles || [], false)
    window.dispatchEvent(new CustomEvent('auth:login', { detail: { username } }))
    return authData
  },

  /** Registra una cuenta nueva de cliente en `/auth/register` e inicia su sesión automáticamente. */
  async register(data: RegisterRequest): Promise<AuthResponse> {
    const response = await api.post<ApiResponse<AuthResponse> | AuthResponse>('/auth/register', data)
    const authData = unwrapApiResponse(response.data)
    const { accessToken, refreshToken, username, roles, permissions } = authData
    localStorage.setItem('coffee_access_token', accessToken)
    localStorage.setItem('coffee_refresh_token', refreshToken)
    localStorage.setItem(
      'coffee_user',
      JSON.stringify({
        username,
        roles: roles || [],
        permissions: permissions || [],
        email: authData.email || data.email,
      })
    )
    transferGuestCartOnAuth(username, roles || [], true)
    window.dispatchEvent(new CustomEvent('auth:register', { detail: { username } }))
    return authData
  },

  /** Cierra la sesión local eliminando tokens, carritos temporales y notificando a la UI (`auth:logout`). */
  logout(): void {
    localStorage.removeItem('coffee_access_token')
    localStorage.removeItem('coffee_refresh_token')
    localStorage.removeItem('coffee_user')
    localStorage.removeItem(LEGACY_CART_KEY)
    localStorage.removeItem(GUEST_CART_KEY)
    window.dispatchEvent(new Event('auth:logout'))
  },

  /** Devuelve el perfil de usuario guardado en localStorage o `null` si no existe o es inválido. */
  getCurrentUser(): User | null {
    const userStr = localStorage.getItem('coffee_user')
    if (!userStr) return null
    try {
      return JSON.parse(userStr) as User
    } catch {
      return null
    }
  },

  /** Recupera el Access Token JWT vigente para encabezados Authorization. */
  getToken(): string | null {
    return localStorage.getItem('coffee_access_token')
  },

  /** Indica si existe un Access Token almacenado en el navegador. */
  isAuthenticated(): boolean {
    return Boolean(this.getToken())
  },

  /** Comprueba si el usuario posee el rol indicado (con bypass implícito para `ROLE_ADMIN`). */
  hasRole(role: string): boolean {
    const user = this.getCurrentUser()
    if (!user || !user.roles) return false
    return user.roles.includes(role) || user.roles.includes('ROLE_ADMIN')
  },

  /** Evalúa un permiso granular PBAC contra la lista de permisos o rol Administrador. */
  hasPermission(permission: string): boolean {
    const user = this.getCurrentUser()
    if (!user) return false
    if (Array.isArray(user.permissions)) {
      return user.permissions.includes(permission)
    }
    return Boolean(user.roles?.includes('ROLE_ADMIN'))
  },
}

export default authService
