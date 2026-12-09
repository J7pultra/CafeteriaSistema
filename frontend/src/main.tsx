/**
 * Punto de entrada principal del frontend de Sistema Café.
 *
 * Paso 1: Importa la hoja de estilos global (`./index.css`) antes de montar el árbol de React.
 * Paso 2: Inicializa el root concurrente de React 19 sobre `#root` envuelto en `StrictMode`
 * para detectar efectos secundarios impuros y problemas de ciclo de vida en desarrollo.
 */
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
