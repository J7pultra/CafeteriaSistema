import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { CartProvider } from '../context/CartContext'
import Sidebar from '../components/layout/Sidebar'
import AuditLogsPage from '../pages/AuditLogsPage'
import auditService from '../services/auditService'

vi.mock('../services/auditService', () => ({
  default: {
    searchAuditLogs: vi.fn(),
  },
}))

describe('AuditLogsPage & PBAC Sidebar Visibility', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  it('hides Auditoría link in Sidebar when user lacks AUDIT_READ permission', () => {
    localStorage.setItem('coffee_access_token', 'token-barista')
    localStorage.setItem(
      'coffee_user',
      JSON.stringify({
        id: 2,
        username: 'barista',
        email: 'barista@sistemacafe.com',
        roles: ['ROLE_BARISTA'],
        permissions: ['ORDER_LIST', 'STOCK_ADJUST'],
      })
    )

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter>
            <Sidebar />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    expect(screen.queryByTestId('sidebar-audit-link')).not.toBeInTheDocument()
  })

  it('shows Auditoría link in Sidebar when user has AUDIT_READ permission', () => {
    localStorage.setItem('coffee_access_token', 'token-auditor')
    localStorage.setItem(
      'coffee_user',
      JSON.stringify({
        id: 5,
        username: 'auditor_ti',
        email: 'auditor@sistemacafe.com',
        roles: ['ROLE_AUDITOR'],
        permissions: ['AUDIT_READ'],
      })
    )

    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter>
            <Sidebar />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    expect(screen.getByTestId('sidebar-audit-link')).toBeInTheDocument()
  })

  it('renders audit logs from backend and opens JSON diff modal on click', async () => {
    vi.mocked(auditService.searchAuditLogs).mockResolvedValueOnce({
      content: [
        {
          id: 101,
          timestamp: '2026-11-26T15:00:00Z',
          actorUsername: 'admin',
          actorRole: 'ROLE_ADMIN',
          actionType: 'UPDATE',
          entityName: 'Product',
          entityId: '4',
          previousStateJson: '{"unitPrice":3.0}',
          newStateJson: '{"unitPrice":3.5}',
          ipAddress: '127.0.0.1',
          httpMethod: 'PUT',
          endpoint: '/api/v1/products/4',
          httpStatus: 200,
          traceId: 'trace-ui-01',
          details: 'Ejecución auditada de updateProduct',
        },
      ],
      page: 0,
      size: 15,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    render(
      <MemoryRouter>
        <AuditLogsPage />
      </MemoryRouter>
    )

    await waitFor(() => {
      expect(screen.getByText('Visor de Auditoría')).toBeInTheDocument()
      expect(screen.getByText('trace-ui-01')).toBeInTheDocument()
      expect(screen.getByText('UPDATE')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: /Ver/i }))

    expect(screen.getByText('Evento de Auditoría #101')).toBeInTheDocument()
    expect(screen.getAllByText(/unitPrice/)).toHaveLength(2)
  })
})
