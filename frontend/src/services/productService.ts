import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type { ApiResponse, PagedResponse, Product, ProductRequest } from '../types'

export type PageResponse<T> = PagedResponse<T>

/**
 * Servicio HTTP CRUD para catálogo de productos, búsqueda por SKU, reposición de stock y alertas.
 */
export const productService = {
  /** Lista el catálogo paginado de productos activos. */
  async getProducts(page = 0, size = 20): Promise<PagedResponse<Product>> {
    const response = await api.get<ApiResponse<PagedResponse<Product>> | PagedResponse<Product>>('/products', {
      params: { page, size },
    })
    return unwrapPagedResponse(response.data)
  },

  /** Obtiene detalle de un producto por ID. */
  async getProductById(id: number): Promise<Product> {
    const response = await api.get<ApiResponse<Product> | Product>(`/products/${id}`)
    return unwrapApiResponse(response.data)
  },

  /** Obtiene detalle de un producto mediante su código SKU único. */
  async getProductBySku(sku: string): Promise<Product> {
    const response = await api.get<ApiResponse<Product> | Product>(`/products/sku/${sku}`)
    return unwrapApiResponse(response.data)
  },

  /** Consulta productos con stock menor o igual al umbral crítico configurado (10 por defecto). */
  async getLowStockProducts(threshold = 10): Promise<Product[]> {
    const response = await api.get<ApiResponse<Product[]> | Product[]>('/products/low-stock', {
      params: { threshold },
    })
    return unwrapApiResponse(response.data)
  },

  /** Crea un producto nuevo en catálogo (requiere rol Administrador). */
  async createProduct(product: ProductRequest): Promise<Product> {
    const response = await api.post<ApiResponse<Product> | Product>('/products', product)
    return unwrapApiResponse(response.data)
  },

  /** Suma unidades adicionales al inventario de un producto mediante operación `ADD`. */
  async updateStock(id: number, quantityToAdd: number): Promise<Product> {
    const response = await api.patch<ApiResponse<Product> | Product>(`/products/${id}/stock`, {
      quantity: quantityToAdd,
      operation: 'ADD',
    })
    return unwrapApiResponse(response.data)
  },

  /** Desactiva lógicamente un producto del catálogo activo. */
  async deleteProduct(id: number): Promise<void> {
    await api.delete(`/products/${id}`)
  },
}

export default productService
