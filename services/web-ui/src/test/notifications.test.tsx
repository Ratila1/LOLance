import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '@/App'

function seedAuth() {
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
}

function jsonResponse(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(body === null ? '' : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    }),
  )
}

afterEach(() => {
  localStorage.clear()
  sessionStorage.clear()
  vi.restoreAllMocks()
})

beforeEach(() => {
  localStorage.setItem('lolance_demo', '1')
})

describe('Notifications & Telegram UI', () => {
  it('links Telegram and creates PRICE_ABOVE and DAILY_DIGEST subscriptions in Profile', async () => {
    seedAuth()
    const createdSubs: Array<{
      id: string
      type: string
      ticker: string | null
      thresholdMinor: number | null
      oneShot: boolean
      active: boolean
    }> = []

    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = init?.method ?? 'GET'

      if (url === '/api/me') {
        return jsonResponse({
          playerId: 'player-123',
          email: 'user@lolance.ru',
          displayName: 'CapyTrader',
          kind: 'USER',
        })
      }
      if (url === '/api/telegram/status') {
        return jsonResponse({ linked: false, chatIdMasked: null })
      }
      if (url === '/api/telegram/link' && method === 'GET') {
        return jsonResponse({
          code: 'BW8VMP83',
          expiresAt: '2026-12-17T12:00:00Z',
          botUsername: 'lolance_notify_bot',
        })
      }
      if (url === '/api/telegram/link' && method === 'POST') {
        return jsonResponse(
          {
            code: 'NEW99881',
            expiresAt: '2026-12-17T12:10:00Z',
            botUsername: 'lolance_notify_bot',
          },
          201,
        )
      }
      if (url === '/api/subscriptions' && method === 'GET') {
        return jsonResponse(createdSubs)
      }
      if (url === '/api/subscriptions' && method === 'POST') {
        const body = JSON.parse(String(init?.body)) as {
          type: string
          ticker: string | null
          thresholdMinor: number | null
          oneShot?: boolean | null
        }
        const item = {
          id: `sub-${createdSubs.length + 1}`,
          type: body.type,
          ticker: body.ticker,
          thresholdMinor: body.thresholdMinor,
          oneShot: Boolean(body.oneShot),
          active: true,
        }
        createdSubs.unshift(item)
        return jsonResponse(item, 201)
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/profile?tab=subscribe']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { name: 'Привязка Telegram' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Получить код привязки' }))
    expect(await screen.findByText('BW8VMP83')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Открыть @lolance_notify_bot/i })).toHaveAttribute(
      'href',
      'https://t.me/lolance_notify_bot?start=BW8VMP83',
    )

    await userEvent.click(screen.getByRole('button', { name: 'Новый код' }))
    expect(await screen.findByText('NEW99881')).toBeInTheDocument()

    const priceInput = screen.getByLabelText('Ценовой порог, М')
    await userEvent.clear(priceInput)
    await userEvent.type(priceInput, '150.5')
    await userEvent.click(screen.getByRole('button', { name: 'Подписаться' }))

    expect(await screen.findByText(/Подписка создана: Рынок: цена выше порога · CAPY/)).toBeInTheDocument()

    const postCall = fetchMock.mock.calls.find(
      ([u, i]) => u === '/api/subscriptions' && i?.method === 'POST',
    )
    expect(postCall).toBeTruthy()
    expect((postCall?.[1]?.headers as Record<string, string>).Authorization).toBe('Bearer test-jwt-token')
    expect(JSON.parse(String(postCall?.[1]?.body))).toMatchObject({
      type: 'MARKET_PRICE_ABOVE',
      ticker: 'CAPY',
      thresholdMinor: 15050,
    })

    const typeSelect = screen.getByLabelText('Тип уведомления')
    await userEvent.selectOptions(typeSelect, 'PRICE_ABOVE')
    await userEvent.click(screen.getByRole('button', { name: 'Подписаться' }))
    expect(await screen.findByText(/Подписка создана: Сделка: цена выше порога · CAPY/)).toBeInTheDocument()

    await userEvent.selectOptions(typeSelect, 'DAILY_DIGEST')
    await userEvent.click(screen.getByRole('button', { name: 'Подписаться' }))
    expect(await screen.findByText(/Подписка создана: Дневной дайджест/)).toBeInTheDocument()
  })

  it('displays subscriptions with ticker statuses and deletes a subscription', async () => {
    seedAuth()
    let subs = [
      {
        id: 'sub-1',
        type: 'PRICE_ABOVE',
        ticker: 'CAPY',
        thresholdMinor: 15000,
        oneShot: true,
        active: true,
      },
      {
        id: 'sub-2',
        type: 'NEWS',
        ticker: null,
        thresholdMinor: null,
        oneShot: false,
        active: false,
      },
    ]

    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = init?.method ?? 'GET'
      if (url === '/api/me') {
        return jsonResponse({
          playerId: 'player-123',
          email: 'user@lolance.ru',
          displayName: 'CapyTrader',
          kind: 'USER',
        })
      }
      if (url === '/api/telegram/status') {
        return jsonResponse({ linked: true, chatIdMasked: '12***89' })
      }
      if (url === '/api/subscriptions' && method === 'GET') {
        return jsonResponse(subs)
      }
      if (url === '/api/subscriptions/sub-1' && method === 'DELETE') {
        subs = subs.filter((s) => s.id !== 'sub-1')
        return Promise.resolve(new Response(null, { status: 204 }))
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/profile?tab=subscriptions']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { name: 'Мои подписки и статусы тикеров' })).toBeInTheDocument()
    const table = screen.getByRole('table')
    expect(within(table).getByText('CAPY')).toBeInTheDocument()
    expect(within(table).getByText('Торгуется')).toBeInTheDocument()
    expect(within(table).getByText('Одноразовая')).toBeInTheDocument()
    expect(within(table).getByText('Все тикеры')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Удалить подписку CAPY' }))
    expect(within(table).queryByText('CAPY')).not.toBeInTheDocument()
  })

  it('opens quick ticker subscribe modal from MarketPage and MemeCardPage', async () => {
    seedAuth()
    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = init?.method ?? 'GET'
      if (url === '/api/me') {
        return jsonResponse({
          playerId: 'player-123',
          email: 'user@lolance.ru',
          displayName: 'CapyTrader',
          kind: 'USER',
        })
      }
      if (url === '/api/telegram/status') {
        return jsonResponse({ linked: true, chatIdMasked: '12***89' })
      }
      if (url === '/api/subscriptions' && method === 'GET') {
        return jsonResponse([])
      }
      if (url === '/api/subscriptions' && method === 'POST') {
        const body = JSON.parse(String(init?.body)) as { type: string; ticker: string | null; thresholdMinor: number | null }
        return jsonResponse(
          {
            id: 'sub-modal-1',
            type: body.type,
            ticker: body.ticker,
            thresholdMinor: body.thresholdMinor,
            oneShot: false,
            active: true,
          },
          201,
        )
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/exchange']}>
        <App />
      </MemoryRouter>,
    )

    await userEvent.click(await screen.findByRole('button', { name: 'Уведомления для CAPY' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog.parentElement).toBe(document.body)
    expect(within(dialog).getByRole('heading', { name: /Капибара \(CAPY\)/ })).toBeInTheDocument()

    await userEvent.click(within(dialog).getByRole('button', { name: 'Подписаться' }))
    expect(await within(dialog).findByText(/Подписка создана: Рынок: цена выше порога · CAPY/)).toBeInTheDocument()
  })

  it('supports switching market vs trade alerts with fairPrice presets, no-trades warning, and list badges in live mode', async () => {
    localStorage.removeItem('lolance_demo')
    seedAuth()
    const createdSubs: Array<{
      id: string
      type: string
      ticker: string | null
      thresholdMinor: number | null
      oneShot: boolean
      active: boolean
    }> = [
      {
        id: 'sub-mkt-1',
        type: 'MARKET_PRICE_ABOVE',
        ticker: 'CAPY',
        thresholdMinor: 3000,
        oneShot: false,
        active: true,
      },
      {
        id: 'sub-trd-1',
        type: 'PRICE_BELOW',
        ticker: 'CAPY',
        thresholdMinor: 900,
        oneShot: true,
        active: true,
      },
    ]

    const liveInstrument = {
      ticker: 'CAPY',
      memeId: 'meme-capy',
      status: 'TRADING',
      lastPriceMinor: 1000,
      totalShares: 10000,
      listedAt: '2026-12-21T08:22:37Z',
      meme: {
        id: 'meme-capy',
        ticker: 'CAPY',
        title: 'Капибара',
        description: 'Чилл',
        imageUrl: '/images/capy.webp',
        contentType: 'image/webp',
        fileSizeBytes: null,
        source: 'STARTER',
        sourceChannel: 'pin',
        viralityScore: 70,
        trendPhase: 'RISING',
        status: 'ACTIVE',
        tags: [],
        createdAt: '2026-12-21T08:22:37Z',
        updatedAt: '2026-12-21T08:22:37Z',
      },
      marketQuote: {
        ticker: 'CAPY',
        lastPriceMinor: 1000,
        change1mPct: 0,
        change15mPct: 0,
        change24hPct: 0,
        volume15m: 0,
        asOf: '2026-12-21T08:25:00Z',
        fairPriceMinor: 2500,
        fairChange1mPct: 2.0,
        fairChange15mPct: 10.0,
        fairChange24hPct: 15.0,
        hasTrades: false,
        initialPriceMinor: 1000,
      },
    }

    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = init?.method ?? 'GET'
      if (url === '/graphql') {
        const body = init?.body ? (JSON.parse(String(init.body)) as { query?: string }) : {}
        if (body.query?.includes('GetInstruments')) {
          return jsonResponse({ data: { instruments: [liveInstrument] } })
        }
        if (body.query?.includes('GetAccountSummary')) {
          return jsonResponse({
            data: {
              accountSummary: {
                portfolio: { cashMinor: 100000, reservedMinor: 0, positions: [] },
                orders: [],
                trades: [],
              },
            },
          })
        }
        if (body.query?.includes('GetMarketQuotes')) {
          return jsonResponse({ data: { marketQuotes: [liveInstrument.marketQuote] } })
        }
        return jsonResponse({}, 404)
      }
      if (url === '/api/me') {
        return jsonResponse({
          playerId: 'player-123',
          email: 'user@lolance.ru',
          displayName: 'CapyTrader',
          kind: 'USER',
        })
      }
      if (url === '/api/telegram/status') {
        return jsonResponse({ linked: true, chatIdMasked: '12***89' })
      }
      if (url === '/api/subscriptions' && method === 'GET') {
        return jsonResponse(createdSubs)
      }
      if (url === '/api/subscriptions' && method === 'POST') {
        const body = JSON.parse(String(init?.body)) as {
          type: string
          ticker: string | null
          thresholdMinor: number | null
          oneShot?: boolean | null
        }
        const item = {
          id: `sub-${createdSubs.length + 1}`,
          type: body.type,
          ticker: body.ticker,
          thresholdMinor: body.thresholdMinor,
          oneShot: Boolean(body.oneShot),
          active: true,
        }
        createdSubs.unshift(item)
        return jsonResponse(item, 201)
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/profile?tab=subscribe']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByText(/Рыночная цена:/)).toBeInTheDocument()
    const priceInput = screen.getByLabelText('Ценовой порог, М') as HTMLInputElement
    expect(priceInput.value).toBe('26.25')

    await userEvent.click(screen.getByRole('button', { name: '-10%' }))
    expect(priceInput.value).toBe('22.50')

    const typeSelect = screen.getByLabelText('Тип уведомления')
    await userEvent.selectOptions(typeSelect, 'MARKET_PRICE_BELOW')
    await userEvent.click(screen.getByRole('button', { name: 'Подписаться' }))
    expect(await screen.findByText(/Подписка создана: Рынок: цена ниже порога · CAPY/)).toBeInTheDocument()

    await userEvent.selectOptions(typeSelect, 'PRICE_ABOVE')
    expect(await screen.findByText(/Сделок по тикеру ещё не было/)).toBeInTheDocument()
    expect(screen.getByText(/Цена последней сделки:/)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /Мои подписки/i }))
    const table = await screen.findByRole('table')
    expect(within(table).getAllByText('Рынок').length).toBeGreaterThanOrEqual(2)
    expect(within(table).getByText('Сделка')).toBeInTheDocument()
    expect(within(table).getByText(/\+20\.0% от рыночной/)).toBeInTheDocument()
    expect(within(table).getByText('Ожидает реальных сделок')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Фильтр по типу' }))
    await userEvent.click(screen.getByRole('option', { name: 'Сделка: цена ниже порога' }))
    expect(within(table).queryByText('Рынок')).not.toBeInTheDocument()
    expect(within(table).getByText('Сделка')).toBeInTheDocument()
  })

  it('shows direct Telegram bot link both before and after linking when botUsername is returned by status', async () => {
    seedAuth()
    let linkedState = false
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = typeof input === 'string' ? input : input.toString()
      if (url === '/api/me') {
        return jsonResponse({
          playerId: 'player-123',
          email: 'user@lolance.ru',
          displayName: 'CapyTrader',
          kind: 'USER',
        })
      }
      if (url === '/api/telegram/status') {
        return jsonResponse({
          linked: linkedState,
          chatIdMasked: linkedState ? '***6789' : null,
          botUsername: '@lolance_notify_bot',
        })
      }
      if (url === '/api/subscriptions') {
        return jsonResponse([])
      }
      return jsonResponse({}, 404)
    })

    render(
      <MemoryRouter initialEntries={['/profile?tab=subscribe']}>
        <App />
      </MemoryRouter>,
    )

    const preLink = await screen.findByRole('link', { name: /Перейти к боту @lolance_notify_bot/i })
    expect(preLink).toHaveAttribute('href', 'https://t.me/lolance_notify_bot')
    expect(preLink).toHaveAttribute('target', '_blank')

    linkedState = true
    await userEvent.click(screen.getByRole('button', { name: 'Проверить статус' }))

    const linkedBotLink = await screen.findByRole('link', { name: /Открыть бота @lolance_notify_bot/i })
    expect(linkedBotLink).toHaveAttribute('href', 'https://t.me/lolance_notify_bot')
    expect(linkedBotLink).toHaveAttribute('target', '_blank')
  })
})
