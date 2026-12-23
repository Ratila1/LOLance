import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import { graphqlRequest } from '@/api/graphql'
import { AuthProvider, useAuth } from '@/store/AuthContext'

function jsonResponse(status: number, body: unknown) {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => JSON.stringify(body),
    json: async () => body,
  } as unknown as Response
}

function authPayload(accessToken: string, refreshToken: string) {
  return {
    accessToken,
    tokenType: 'Bearer',
    expiresInSeconds: 3600,
    refreshToken,
    refreshExpiresInSeconds: 2592000,
    player: {
      playerId: 'p1',
      email: 'user@example.com',
      displayName: 'Alice',
      emailVerified: true,
    },
  }
}

function Probe() {
  const auth = useAuth()
  return <div data-testid="auth-state">{auth.user ? auth.user.displayName : 'guest'}:{String(auth.isAuthenticated)}</div>
}

describe('web session refresh', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  afterEach(() => {
    cleanup()
    vi.restoreAllMocks()
  })

  it('refreshes an expired access token on mount and keeps the user signed in', async () => {
    localStorage.setItem('lolance_auth_token', 'expired')
    localStorage.setItem('lolance_refresh_token', 'refresh-1')
    localStorage.setItem('lolance_auth_user', JSON.stringify({
      playerId: 'p1',
      email: 'user@example.com',
      displayName: 'Alice',
    }))

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url === '/api/auth/refresh' && init?.method === 'POST') {
        expect(JSON.parse(String(init.body))).toEqual({ refreshToken: 'refresh-1' })
        return jsonResponse(200, authPayload('fresh', 'refresh-2'))
      }
      if (url === '/api/me') {
        const authorization = new Headers(init?.headers).get('Authorization')
        if (authorization === 'Bearer fresh') {
          return jsonResponse(200, {
            playerId: 'p1',
            displayName: 'Alice',
            kind: 'HUMAN',
            email: 'user@example.com',
            avatarUrl: null,
          })
        }
        return jsonResponse(401, { title: 'Unauthorized', code: 'UNAUTHORIZED' })
      }
      throw new Error(`unexpected fetch ${url}`)
    })
    vi.stubGlobal('fetch', fetchMock)

    render(<AuthProvider><Probe /></AuthProvider>)

    await waitFor(() => {
      expect(screen.getByTestId('auth-state').textContent).toBe('Alice:true')
    })
    expect(localStorage.getItem('lolance_auth_token')).toBe('fresh')
    expect(localStorage.getItem('lolance_refresh_token')).toBe('refresh-2')
    expect(fetchMock.mock.calls.filter(([url]) => String(url) === '/api/auth/refresh')).toHaveLength(1)
  })

  it('retries a GraphQL 401 once with a rotated token', async () => {
    localStorage.setItem('lolance_auth_token', 'expired')
    localStorage.setItem('lolance_refresh_token', 'refresh-1')

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      if (url === '/api/auth/refresh' && init?.method === 'POST') {
        expect(JSON.parse(String(init.body))).toEqual({ refreshToken: 'refresh-1' })
        return jsonResponse(200, authPayload('fresh', 'refresh-2'))
      }
      if (url === '/graphql') {
        const authorization = new Headers(init?.headers).get('Authorization')
        if (authorization === 'Bearer fresh') {
          return jsonResponse(200, { data: { viewer: { id: 'p1' } } })
        }
        return jsonResponse(401, { title: 'Unauthorized', code: 'UNAUTHORIZED' })
      }
      throw new Error(`unexpected fetch ${url}`)
    })
    vi.stubGlobal('fetch', fetchMock)

    const data = await graphqlRequest<{ viewer: { id: string } }>('query { viewer { id } }')

    expect(data).toEqual({ viewer: { id: 'p1' } })
    expect(localStorage.getItem('lolance_auth_token')).toBe('fresh')
    expect(localStorage.getItem('lolance_refresh_token')).toBe('refresh-2')
    const graphqlCalls = fetchMock.mock.calls.filter(([url]) => String(url) === '/graphql')
    expect(graphqlCalls).toHaveLength(2)
  })
})
