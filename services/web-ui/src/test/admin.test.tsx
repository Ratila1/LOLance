import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '@/App'

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(body === null ? '' : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    }),
  )
}

afterEach(() => {
  sessionStorage.clear()
  vi.restoreAllMocks()
})

describe('AdminNotificationsPage', () => {
  it('renders /admin link in footer and operates digest & DLQ admin endpoints', async () => {
    let dlqItems = [
      {
        payload: JSON.stringify({
          notificationId: 'sub-1:trade-99',
          playerId: 'player-123',
          kind: 'PRICE_ABOVE',
          text: 'CAPY превысил 150,00 М',
          createdAt: '2026-12-17T08:00:00Z',
          attempt: 5,
        }),
        headers: { 'x-attempt': 5 },
      },
    ]

    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = init?.method ?? 'GET'
      const adminToken = (init?.headers as Record<string, string> | undefined)?.['X-Admin-Token']

      if (url.startsWith('/admin/')) {
        if (adminToken !== 'secret-admin') {
          return jsonResponse({ title: 'Unauthorized', status: 401, detail: 'Invalid admin token' }, 401)
        }
        if (url.startsWith('/admin/dlq?') && method === 'GET') {
          return jsonResponse({ count: dlqItems.length, messages: dlqItems })
        }
        if (url.startsWith('/admin/digest/run') && method === 'POST') {
          return jsonResponse({ digestDay: '2026-12-17', enqueuedCount: 4 })
        }
        if (url === '/admin/dlq/sub-1%3Atrade-99/replay' && method === 'POST') {
          dlqItems = []
          return Promise.resolve(new Response(null, { status: 200 }))
        }
        if (url === '/admin/dlq/replay' && method === 'POST') {
          const count = dlqItems.length
          dlqItems = []
          return jsonResponse({ replayedCount: count })
        }
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <App />
      </MemoryRouter>,
    )
    await screen.findByRole('heading', { level: 1 })

    expect(screen.getByRole('link', { name: 'Админ-панель' })).toHaveAttribute('href', '/admin')

    const tokenInput = screen.getByLabelText('X-Admin-Token')
    await userEvent.type(tokenInput, 'wrong-token')
    await userEvent.click(screen.getByRole('button', { name: 'Открыть панель' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Доступ запрещён')

    await userEvent.clear(tokenInput)
    await userEvent.type(tokenInput, 'secret-admin')
    await userEvent.click(screen.getByRole('button', { name: 'Открыть панель' }))

    expect(await screen.findByText('Админ-доступ активен')).toBeInTheDocument()
    expect(screen.getByText('sub-1:trade-99')).toBeInTheDocument()
    expect(screen.getByText('CAPY превысил 150,00 М')).toBeInTheDocument()

    const digestDay = screen.getByLabelText('Дата дайджеста (опционально)')
    await userEvent.type(digestDay, '2026-12-17')
    await userEvent.click(screen.getByRole('button', { name: 'Запустить дайджест' }))
    expect(await screen.findByText(/Дайджест за/)).toHaveTextContent('4')

    const dlqSection = screen.getByRole('heading', { name: 'Очередь DLQ (notify.dlq)' }).closest('section')!
    await userEvent.click(within(dlqSection).getByRole('button', { name: 'Переотправить' }))
    expect(await screen.findByText(/Уведомление sub-1:trade-99 поставлено на повторную отправку/)).toBeInTheDocument()
  })
})
