import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '@/App'

afterEach(() => {
  localStorage.clear()
  vi.restoreAllMocks()
})

describe('ProfilePage', () => {
  it('shows login prompt when unauthenticated', async () => {
    render(
      <MemoryRouter initialEntries={['/profile']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Профиль')
    expect(screen.getByRole('heading', { name: 'Нужен вход' })).toBeInTheDocument()
    expect(screen.getAllByRole('main')).toHaveLength(1)
  })

  it('shows account info, portfolio summary, and rotates API key when authenticated', async () => {
    localStorage.setItem('lolance_auth_token', 'test-jwt-token')
    localStorage.setItem(
      'lolance_auth_user',
      JSON.stringify({
        playerId: 'player-123',
        email: 'user@lolance.ru',
        displayName: 'CapyTrader',
        kind: 'USER',
      }),
    )

    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = typeof input === 'string' ? input : input.toString()
      if (url === '/api/me') {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              playerId: 'player-123',
              email: 'user@lolance.ru',
              displayName: 'CapyTrader',
              kind: 'USER',
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          ),
        )
      }
      if (url === '/api/me/api-key/rotate') {
        return Promise.resolve(
          new Response(
            JSON.stringify({ apiKey: 'lol_secret_key_123', prefix: 'lol_secr' }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          ),
        )
      }
      return Promise.resolve(new Response('{}', { status: 404 }))
    })

    render(
      <MemoryRouter initialEntries={['/profile']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { name: 'CapyTrader' })).toBeInTheDocument()
    expect(screen.getByText('user@lolance.ru')).toBeInTheDocument()
    expect(screen.getByText('player-123')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Портфель' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Выпустить / ротировать ключ' }))
    expect(await screen.findByText('lol_secret_key_123')).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledWith('/api/me/api-key/rotate', expect.any(Object))
  })
})
