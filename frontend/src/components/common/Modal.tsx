import React from 'react'
import { X } from 'lucide-react'

/**
 * Propiedades del diálogo modal genérico {@link Modal}.
 */
interface ModalProps {
  isOpen: boolean
  onClose: () => void
  title: string
  children: React.ReactNode
  footer?: React.ReactNode
}

/**
 * Ventana modal accesible (`role="dialog"`, `aria-modal="true"`) con cierre al hacer
 * clic sobre el fondo oscuro (backdrop) y bloqueo de propagación en el cuerpo interno.
 */
export const Modal: React.FC<ModalProps> = ({ isOpen, onClose, title, children, footer }) => {
  // Evita montar el nodo DOM cuando el modal permanece cerrado
  if (!isOpen) return null

  return (
    <div className="modal-overlay" onClick={onClose} data-testid="modal-overlay">
      {/* Contenedor central del diálogo: detiene propagación para no cerrar al interactuar dentro */}
      <div
        className="modal-content"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="modal-title"
      >
        {/* Cabecera del modal con título enlazado a aria-labelledby y botón de cierre */}
        <div className="modal-header">
          <h2 id="modal-title" className="modal-title">
            {title}
          </h2>
          <button
            onClick={onClose}
            aria-label="Cerrar modal"
            style={{ color: 'var(--text-muted)', display: 'flex', alignItems: 'center' }}
          >
            <X size={20} />
          </button>
        </div>

        {/* Cuerpo dinámico inyectado mediante children */}
        <div className="modal-body">{children}</div>

        {/* Pie opcional para acciones secundarias o botones de confirmación */}
        {footer && <div className="modal-footer">{footer}</div>}
      </div>
    </div>
  )
}

export default Modal
