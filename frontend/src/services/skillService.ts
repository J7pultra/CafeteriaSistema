import api from './api'
import type { CoffeeSkillDescriptor, SkillExecutionResponse } from '../types'

/**
 * Servicio HTTP para descubrir y ejecutar habilidades técnicas especializadas de barismo en el backend.
 */
export const skillService = {
  /** Lista el catálogo de skills interactivos disponibles para baristas y administración. */
  async getSkills(): Promise<CoffeeSkillDescriptor[]> {
    const response = await api.get<CoffeeSkillDescriptor[]>('/skills')
    return response.data
  },

  /** Ejecuta un skill específico enviando parámetros dinámicos y devolviendo el resultado técnico. */
  async executeSkill(
    skillId: string,
    parameters: Record<string, unknown> = {}
  ): Promise<SkillExecutionResponse> {
    const response = await api.post<SkillExecutionResponse>(
      `/skills/${skillId}/execute`,
      { parameters }
    )
    return response.data
  },
}

export default skillService
