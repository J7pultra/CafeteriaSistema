import { describe, it, expect, beforeEach } from 'vitest'
import { render } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import RouteSeo from '../components/common/RouteSeo'

describe('RouteSeo', () => {
  beforeEach(() => {
    document.head.innerHTML = ''
    document.title = ''
  })

  it('sets indexable metadata and canonical URL for /store', () => {
    render(
      <MemoryRouter initialEntries={['/store']}>
        <RouteSeo />
      </MemoryRouter>
    )

    expect(document.title).toContain('CafeteriaHuertas')
    expect(document.head.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe(
      'https://cafeteriahuertas.vercel.app/store'
    )
    expect(document.head.querySelector('meta[name="robots"]')?.getAttribute('content')).toBe(
      'index, follow'
    )
  })

  it('marks /login and internal routes as noindex, nofollow', () => {
    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <RouteSeo />
      </MemoryRouter>
    )

    expect(document.head.querySelector('meta[name="robots"]')?.getAttribute('content')).toBe(
      'noindex, nofollow'
    )
    expect(document.head.querySelector('link[rel="canonical"]')?.getAttribute('href')).toBe(
      'https://cafeteriahuertas.vercel.app/dashboard'
    )
  })
})
