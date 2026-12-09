/**
 * Pruebas de tienda de clientes (`CustomerStorePage`), filtros de catálogo y adición de productos al carrito.
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { CartProvider } from '../context/CartContext'
import CustomerStorePage from '../pages/CustomerStorePage'
import productService from '../services/productService'
import customerService from '../services/customerService'

vi.mock('../services/productService', () => ({
  default: {
    getProducts: vi.fn(),
  },
}))

vi.mock('../services/customerService', () => ({
  default: {
    getMyProfile: vi.fn(),
    getCustomerByEmail: vi.fn(),
  },
}))

describe('CustomerStorePage Component', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()

    localStorage.setItem('coffee_access_token', 'mock_jwt_token')
    localStorage.setItem(
      'coffee_user',
      JSON.stringify({
        id: 1,
        username: 'cliente_carlos',
        email: 'carlos.mendoza@example.com',
        roles: ['ROLE_CUSTOMER'],
      })
    )

    vi.mocked(productService.getProducts).mockResolvedValue({
      content: [
        {
          id: 1,
          sku: 'BEB-CAP-001',
          name: 'Cappuccino Vainilla',
          description: 'Café cappuccino con toque suave de vainilla.',
          category: 'HOT_BEVERAGES',
          unitPrice: 3.8,
          stockQuantity: 40,
          active: true,
        },
      ],
      page: 0,
      totalElements: 1,
      totalPages: 1,
      size: 20,
      number: 0,
    })

    vi.mocked(customerService.getMyProfile).mockResolvedValue({
      id: 1,
      firstName: 'Carlos',
      lastName: 'Mendoza',
      email: 'carlos.mendoza@example.com',
      tier: 'GOLD',
      loyaltyPoints: 340,
      active: true,
    })
  })

  it('renders customer greeting, tier badge, and available products', async () => {
    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter>
            <CustomerStorePage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    await waitFor(() => {
      expect(screen.getByText(/Menú de Cafetería/i)).toBeInTheDocument()
      expect(screen.getByText('Cappuccino Vainilla')).toBeInTheDocument()
      expect(screen.getByText('$3.80')).toBeInTheDocument()
      expect(screen.getByText(/340 pts/i)).toBeInTheDocument()
    })

    // No debe exponer SKU técnico interno al cliente final y debe aplicar fallback si la imagen falla
    expect(screen.queryByText(/SKU:/i)).not.toBeInTheDocument()
    const img = screen.getByAltText('Cappuccino Vainilla') as HTMLImageElement
    fireEvent.error(img)
    expect(img.src).toContain('data:image/svg+xml')
  })

  it('adds item to cart and updates cart button count', async () => {
    render(
      <AuthProvider>
        <CartProvider>
          <MemoryRouter>
            <CustomerStorePage />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    )

    await waitFor(() => {
      expect(screen.getByText('Cappuccino Vainilla')).toBeInTheDocument()
    })

    const addBtn = screen.getByRole('button', { name: /Agregar/i })
    fireEvent.click(addBtn)

    const cartBtn = screen.getByTestId('cart-drawer-btn')
    expect(cartBtn).toBeInTheDocument()
    expect(screen.getAllByText('1').length).toBeGreaterThanOrEqual(1)
  })
})
