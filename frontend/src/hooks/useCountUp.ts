import { useEffect, useState } from 'react'

/**
 * Anima progresivamente un valor numérico desde `0` hasta `target` usando `requestAnimationFrame`.
 *
 * En modo de pruebas (`import.meta.env.MODE === 'test'`), retorna `target` de forma
 * inmediata y determinística para evitar condiciones de carrera o flakiness temporal.
 *
 * @param target Valor numérico final que se desea alcanzar.
 * @param durationMs Duración total de la interpolación en milisegundos (550ms por defecto).
 * @returns Valor interpolado actual listo para formatear y renderizar en KPIs.
 */
export function useCountUp(target: number, durationMs = 550): number {
  const isTestEnv = import.meta.env.MODE === 'test'
  const [displayValue, setDisplayValue] = useState<number>(() => (isTestEnv ? target : 0))

  useEffect(() => {
    // Paso 1: Omitir animación en Vitest o reiniciar inmediatamente cuando el objetivo es 0
    if (isTestEnv) return
    if (target === 0) {
      setDisplayValue(0)
      return
    }

    // Paso 2: Inicializar marca de tiempo y valor base para la curva cúbica desacelerada
    let frameId: number
    const startTime = performance.now()
    const startVal = 0

    // Paso 3: Iterar cuadro a cuadro interpolando con easing out cúbico hasta completar progress === 1
    const tick = (now: number) => {
      const elapsed = now - startTime
      const progress = Math.min(elapsed / durationMs, 1)
      // Curva Ease-Out Cúbica: 1 - (1 - t)^3 para desaceleración suave al llegar al objetivo
      const eased = 1 - Math.pow(1 - progress, 3)
      setDisplayValue(startVal + (target - startVal) * eased)

      if (progress < 1) {
        frameId = requestAnimationFrame(tick)
      } else {
        setDisplayValue(target)
      }
    }

    frameId = requestAnimationFrame(tick)
    // Paso 4: Cancelar frame pendiente al desmontar o cambiar el objetivo para evitar fugas
    return () => {
      if (frameId) cancelAnimationFrame(frameId)
    }
  }, [target, durationMs, isTestEnv])

  return isTestEnv ? target : displayValue
}

export default useCountUp
