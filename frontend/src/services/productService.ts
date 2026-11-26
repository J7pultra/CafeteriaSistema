import api, { unwrapApiResponse, unwrapPagedResponse } from './api'
import type { ApiResponse, PagedResponse, Product, ProductRequest } from '../types'

export type PageResponse<T> = PagedResponse<T>

export const productService = {
  async getProducts(page = 0, size = 20): Promise<PagedResponse<Product>> {
    const response = await api.get<ApiResponse<PagedResponse<Product>> | PagedResponse<Product>>('/products', {
      params: { page, size },
    })
    return unwrapPagedResponse(response.data)
  },

  async getProductById(id: number): Promise<Product> {
    const response = await api.get<ApiResponse<Product> | Product>(`/products/${id}`)
    return unwrapApiResponse(response.data)
  },

  async getProductBySku(sku: string): Promise<Product> {
    const response = await api.get<ApiResponse<Product> | Product>(`/products/sku/${sku}`)
    return unwrapApiResponse(response.data)
  },

  async getLowStockProducts(threshold = 10): Promise<Product[]> {
    const response = await api.get<ApiResponse<Product[]> | Product[]>('/products/low-stock', {
      params: { threshold },
    })
    return unwrapApiResponse(response.data)
  },

  async createProduct(product: ProductRequest): Promise<Product> {
    const response = await api.post<ApiResponse<Product> | Product>('/products', product)
    return unwrapApiResponse(response.data)
  },

  async updateStock(id: number, quantityToAdd: number): Promise<Product> {
    const response = await api.patch<ApiResponse<Product> | Product>(`/products/${id}/stock`, {
      quantity: quantityToAdd,
      operation: 'ADD',
    })
    return unwrapApiResponse(response.data)
  },

  async deleteProduct(id: number): Promise<void> {
    await api.delete(`/products/${id}`)
  },
}

export default productService
