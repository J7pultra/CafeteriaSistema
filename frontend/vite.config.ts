/// <reference types="vitest/config" />
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

/**
 * Configuración central de Vite y Vitest para el frontend de Sistema Café.
 *
 * - Compila el proyecto con `@vitejs/plugin-react` (JSX + Fast Refresh).
 * - En desarrollo (`port: 5173`), enruta las peticiones de IA/Voz (`/api/stt/transcribe`,
 *   `/api/tts/stream`, `/api/chat/stream`, `/api/chat`) hacia el cliente MCP en `localhost:8000`
 *   y el resto de rutas `/api` hacia el backend Spring Boot en `localhost:8080`.
 * - Configura el entorno de pruebas unitarias con `jsdom` y `setupFiles`.
 */
// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // Puerto estándar del servidor de desarrollo local
    port: 5173,
    proxy: {
      // Paso 1: Rutas específicas de voz e IA hacia el servicio FastAPI/MCP (puerto 8000)
      '/api/stt/transcribe': {
        target: 'http://localhost:8000',
        changeOrigin: true,
        secure: false,
      },
      '/api/tts/stream': {
        target: 'http://localhost:8000',
        changeOrigin: true,
        secure: false,
      },
      '/api/chat/stream': {
        target: 'http://localhost:8000',
        changeOrigin: true,
        secure: false,
      },
      '/api/chat/reset': {
        target: 'http://localhost:8000',
        changeOrigin: true,
        secure: false,
      },
      '/api/chat': {
        target: 'http://localhost:8000',
        changeOrigin: true,
        secure: false,
      },
      // Paso 2: Regla general para endpoints de negocio REST en Spring Boot (puerto 8080)
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        secure: false,
      },
    },
  },
  test: {
    // Habilita globals (describe/it/expect) y DOM simulado para pruebas de componentes y hooks
    globals: true,
    environment: 'jsdom',
    setupFiles: './src/test/setupTests.ts',
    css: true,
  },
})
