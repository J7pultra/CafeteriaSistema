import React, { createContext, useContext, useState, useEffect } from 'react'
import type { User, LoginRequest, RegisterRequest, AuthResponse } from '../types'
import authService from '../services/authService'

/**
 * Contrato expuesto por el contexto global de autenticación (`AuthContext`).
 * Provee estado de sesión JWT, operaciones de acceso/cierre y helpers RBAC/PBAC.
 */
interface AuthContextType {
  user: User | null
  token: string | null
  isAuthenticated: boolean
  isLoading: boolean
  login: (credentials: LoginRequest) => Promise<AuthResponse>
  register: (data: RegisterRequest) => Promise<void>
  logout: () => void
  hasRole: (role: string) => boolean
  hasPermission: (permission: string) => boolean
}

/**
 * Contexto React para compartir el estado de autenticación en toda la aplicación.
 */
export const AuthContext = createContext<AuthContextType | undefined>(undefined)

/**
 * Proveedor de autenticación que sincroniza el estado de React con `authService`
 * y escucha eventos globales `auth:logout` (por ejemplo, expiración de refresh token en `api.ts`).
 */
export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<User | null>(null)
  const [token, setToken] = useState<string | null>(null)
  const [isLoading, setIsLoading] = useState<boolean>(true)

  useEffect(() => {
    // Paso 1: Rehidratar token y usuario persistidos en localStorage al montar
    const savedToken = authService.getToken()
    const savedUser = authService.getCurrentUser()
    if (savedToken && savedUser) {
      setToken(savedToken)
      setUser(savedUser)
    }
    setIsLoading(false)

    // Paso 2: Suscribirse al evento global 'auth:logout' emitido por interceptores HTTP o cierre manual
    const handleLogout = () => {
      setUser(null)
      setToken(null)
    }

    window.addEventListener('auth:logout', handleLogout)
    return () => window.removeEventListener('auth:logout', handleLogout)
  }, [])

  /**
   * Inicia sesión vía `authService.login`, actualiza token y construye el perfil en memoria.
   */
  const login = async (credentials: LoginRequest): Promise<AuthResponse> => {
    // Paso 1: Autenticar contra /auth/login y persistir tokens en localStorage
    const res = await authService.login(credentials)
    setToken(res.accessToken)

    // Paso 2: Resolver correo de respaldo y actualizar el estado de usuario con roles y permisos
    const email =
      res.email ||
      (res.username === 'cliente_carlos'
        ? 'carlos.mendoza@example.com'
        : `${res.username}@sistemacafe.com`)
    setUser({
      id: 1,
      username: res.username,
      email,
      roles: res.roles || [],
      permissions: res.permissions || [],
    })
    return res
  }

  /**
   * Registra un nuevo usuario vía `authService.register` e inicia su sesión automáticamente.
   */
  const register = async (data: RegisterRequest) => {
    // Paso 1: Crear cuenta en /auth/register y guardar JWT resultante
    const res = await authService.register(data)
    setToken(res.accessToken)

    // Paso 2: Hidratar el contexto con el usuario recién registrado
    setUser({
      id: 1,
      username: res.username,
      email: res.email || data.email,
      roles: res.roles || [],
      permissions: res.permissions || [],
    })
  }

  /**
   * Limpia credenciales persistidas mediante `authService.logout` y reinicia el estado en React.
   */
  const logout = () => {
    // Paso 1: Revocar almacenamiento local y emitir evento de limpieza global
    authService.logout()
    // Paso 2: Restablecer usuario y token a null en el árbol de componentes
    setUser(null)
    setToken(null)
  }

  /**
   * Evalúa acceso RBAC comprobando si el usuario posee el rol indicado o `ROLE_ADMIN`.
   */
  const hasRole = (role: string) => {
    if (!user || !user.roles) return false
    return user.roles.includes(role) || user.roles.includes('ROLE_ADMIN')
  }

  /**
   * Evalúa acceso PBAC granular comprobando el arreglo `permissions` (o rol `ROLE_ADMIN` si no existe).
   */
  const hasPermission = (permission: string) => {
    if (!user) return false
    if (Array.isArray(user.permissions)) {
      return user.permissions.includes(permission)
    }
    return Boolean(user.roles?.includes('ROLE_ADMIN'))
  }

  return (
    <AuthContext.Provider
      value={{
        user,
        token,
        isAuthenticated: Boolean(token),
        isLoading,
        login,
        register,
        logout,
        hasRole,
        hasPermission,
      }}
    >
      {children}
    </AuthContext.Provider>
  )
}

/**
 * Hook de conveniencia para consumir `AuthContext` con validación obligatoria de proveedor.
 */
export const useAuth = (): AuthContextType => {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider')
  }
  return context
}
