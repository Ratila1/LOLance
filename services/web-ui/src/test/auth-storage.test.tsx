import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { AuthProvider, useAuth } from '@/store/AuthContext'

function Probe() {
  const { isAuthenticated, user } = useAuth()
  return <span>{isAuthenticated ? user?.email : 'guest'}</span>
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('AuthProvider storage hardening', () => {
  it('не падает при недоступном localStorage при чтении', () => {
    vi.spyOn(globalThis.localStorage, 'getItem').mockImplementation(() => {
      throw new Error('SecurityError')
    })
    vi.spyOn(globalThis.localStorage, 'setItem').mockImplementation(() => {
      throw new Error('QuotaExceededError')
    })

    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    )

    expect(screen.getByText('guest')).toBeInTheDocument()
  })
})
