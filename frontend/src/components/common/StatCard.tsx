import React from 'react'
import { ArrowDownRight, ArrowUpRight } from 'lucide-react'

/**
 * Propiedades de configuración para la tarjeta de métrica {@link StatCard}.
 */
interface StatCardProps {
  title: string
  value: string | number
  subtitle?: string
  icon?: React.ReactNode
  iconBg?: string
  staggerClass?: string
  trend?: {
    value: string
    isPositive: boolean
  }
}

/**
 * Tarjeta KPI del dashboard administrativo con soporte para ícono decorativo,
 * animación escalonada de entrada y badge opcional de tendencia porcentual.
 */
export const StatCard: React.FC<StatCardProps> = ({
  title,
  value,
  subtitle,
  icon,
  iconBg = 'var(--accent-gold-soft)',
  staggerClass = '',
  trend,
}) => {
  return (
    <div
      className={`stat-card ${staggerClass ? `animate-stagger ${staggerClass}` : ''}`}
      data-testid="stat-card"
    >
      {/* Cabecera KPI: título de la métrica e ícono contextual */}
      <div className="stat-header">
        <span className="stat-title">{title}</span>
        {icon && (
          <div className="stat-icon" style={{ backgroundColor: iconBg }}>
            {icon}
          </div>
        )}
      </div>

      {/* Valor numérico principal: key reactiva la animación CSS cuando cambia la cifra */}
      <div key={String(value)} className="stat-value stat-value-animate">
        {value}
      </div>

      {/* Pie informativo: subtítulo descriptivo e indicador direccional de tendencia */}
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
        {subtitle && <div className="stat-subtitle">{subtitle}</div>}
        {trend && (
          <span
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: '3px',
              fontSize: '0.75rem',
              fontWeight: 600,
              color: trend.isPositive ? 'var(--accent-green)' : 'var(--accent-red)',
              marginTop: '6px',
            }}
          >
            {trend.isPositive ? <ArrowUpRight size={13} /> : <ArrowDownRight size={13} />}
            {trend.value}
          </span>
        )}
      </div>
    </div>
  )
}

export default StatCard
