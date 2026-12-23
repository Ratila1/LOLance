import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '@/App'
import { clearCandleCache } from '@/api/marketData'

const pepeInstrument = {
  ticker: 'PEPE',
  memeId: 'meme-pepe-1',
  status: 'TRADING',
  lastPriceMinor: 15000,
  totalShares: 1000,
  listedAt: '2026-12-16T10:00:00Z',
}

const pepeMeme = {
  id: 'meme-pepe-1',
  ticker: 'PEPE',
  title: 'Лягушонок Пепе',
  description: 'Классика рынка.',
  imageUrl: '/images/meme-pepe.webp',
  contentType: 'image/webp',
  fileSizeBytes: null,
  source: 'STARTER',
  sourceChannel: 'pepe',
  viralityScore: 70,
  trendPhase: 'RISING',
  status: 'ACTIVE',
  tags: [],
  createdAt: '2026-12-16T10:00:00Z',
  updatedAt: '2026-12-16T10:00:00Z',
}

function json(body: unknown, status = 200) {
  return Promise.resolve(
    new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    }),
  )
}

function installMock({
  failInstruments = false,
  allowInstruments = () => true,
  candles = [],
  failCandles = false,
}: {
  failInstruments?: boolean
  allowInstruments?: () => boolean
  candles?: unknown[]
  failCandles?: boolean
} = {}) {
  vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
    const url = String(input)
    const body = init?.body ? JSON.parse(String(init.body)) : {}
    const query = String(body.query ?? '')
    const variables = (body.variables ?? {}) as Record<string, unknown>

    if (url.includes('/api/candles/')) {
      return Promise.resolve(failCandles ? new Response('{}', { status: 500 }) : Response.json(candles))
    }
    if (url === '/api/quotes') return Promise.resolve(Response.json([]))
    if (url.includes('/graphql')) {
      if (query.includes('GetInstruments')) {
        if (failInstruments && !allowInstruments()) {
          return Promise.resolve(new Response('{}', { status: 500 }))
        }
        return json({
          data: {
            instruments: [
              {
                ...pepeInstrument,
                meme: pepeMeme,
                marketQuote: {
                  ticker: 'PEPE',
                  lastPriceMinor: 15000,
                  change1mPct: 0,
                  change15mPct: 0,
                  change24hPct: 0,
                  volume15m: 0,
                  asOf: '2026-12-17T10:00:00Z',
                  fairPriceMinor: null,
                  fairChange1mPct: null,
                  fairChange15mPct: null,
                  fairChange24hPct: null,
                  hasTrades: false,
                  initialPriceMinor: 15000,
                },
              },
            ],
          },
        })
      }
      if (query.includes('GetMarketQuotes')) return json({ data: { marketQuotes: [] } })
      if (query.includes('GetMarketLeaderboard')) {
        return json({
          data: {
            marketLeaderboard: {
              asOf: '2026-12-17T10:00:00Z',
              entries: [
                { rank: 1, playerId: 'player-a', displayName: 'Alice', portfolioValueMinor: 1_500_000, cashMinor: 500_000, positionsValueMinor: 1_000_000 },
                { rank: 2, playerId: 'player-b', displayName: 'Bob', portfolioValueMinor: 1_250_000, cashMinor: 250_000, positionsValueMinor: 1_000_000 },
                { rank: 3, playerId: 'player-c', displayName: 'Carol', portfolioValueMinor: 1_100_000, cashMinor: 100_000, positionsValueMinor: 1_000_000 },
                { rank: 4, playerId: 'player-d', displayName: 'Dave', portfolioValueMinor: 950_000, cashMinor: 50_000, positionsValueMinor: 900_000 },
                { rank: 5, playerId: 'player-e', displayName: 'Eve', portfolioValueMinor: 800_000, cashMinor: 0, positionsValueMinor: 800_000 },
              ],
            },
          },
        })
      }
      if (query.includes('GetMemesBatch')) return json({ data: { memesBatch: [pepeMeme] } })
      if (query.includes('GetMarketSeriesBatch')) {
        const tickers = Array.isArray(variables.tickers) ? (variables.tickers as string[]) : []
        const interval = String(variables.interval ?? '1m')
        if (failCandles) {
          return json({
            errors: [{ message: 'Candles request failed (500)', extensions: { status: 500 } }],
          })
        }
        return json({
          data: {
            marketSeriesBatch: tickers.map((ticker) => ({
              ticker,
              interval,
              indicative: false,
              candles,
            })),
          },
        })
      }
      if (query.includes('GetMarketSeries')) {
        const ticker = String(variables.ticker ?? 'PEPE')
        const interval = String(variables.interval ?? '1m')
        if (failCandles) {
          return json({
            errors: [{ message: 'Candles request failed (500)', extensions: { status: 500 } }],
          })
        }
        return json({
          data: {
            marketSeries: {
              ticker,
              interval,
              indicative: false,
              candles,
            },
          },
        })
      }
      if (query.includes('GetAccountSummary')) {
        return json({
          data: {
            accountSummary: {
              portfolio: {
                playerId: 'player-1',
                displayName: 'Тестер',
                balanceMinor: 100000,
                reservedMinor: 0,
                positions: [],
              },
              orders: [],
              trades: [],
            },
          },
        })
      }
      if (query.includes('GetTickerLive')) {
        return json({
          data: {
            tickerLive: {
              ticker: 'PEPE',
              orderBook: {
                ticker: 'PEPE',
                lastPriceMinor: 15000,
                bids: [],
                asks: [],
                asOf: '2026-12-17T10:00:00Z',
              },
              trades: [],
            },
          },
        })
      }
      if (query.includes('GetOrderBook')) {
        return json({
          data: {
            orderBook: {
              ticker: 'PEPE',
              lastPriceMinor: 15000,
              bids: [],
              asks: [],
              asOf: '2026-12-17T10:00:00Z',
            },
          },
        })
      }
      if (query.includes('GetTrades')) return json({ data: { trades: [] } })
      if (query.includes('GetPortfolio')) {
        return json({
          data: {
            portfolio: {
              balanceMinor: 100000,
              reservedMinor: 0,
              positions: [],
            },
          },
        })
      }
      if (query.includes('GetMyOrders')) return json({ data: { myOrders: [] } })
      return json({ data: {} })
    }
    return json({})
  })
}

const renderAt = async (path: string) => {
  const result = render(<MemoryRouter initialEntries={[path]}><App /></MemoryRouter>)
  await screen.findByRole('heading', { level: 1 })
  return result
}

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  clearCandleCache()
  localStorage.removeItem('lolance_demo')
})

describe('exchange frontend fixes', () => {
  it('shows a retry error when a market request hangs instead of staying on the skeleton', async () => {
    localStorage.removeItem('lolance_demo')
    sessionStorage.clear()
    vi.spyOn(globalThis, 'fetch').mockImplementation(
      (_input, init) =>
        new Promise((_resolve, reject) => {
          init?.signal?.addEventListener(
            'abort',
            () => reject(new DOMException('Aborted', 'AbortError')),
            { once: true },
          )
        }),
    )
    await import('@/pages/exchange/MarketPage')
    vi.useFakeTimers()

    try {
      render(
        <MemoryRouter initialEntries={['/exchange']}>
          <App />
        </MemoryRouter>,
      )
      for (let i = 0; i < 10 && !screen.queryByText('Загружаем данные…'); i += 1) {
        await act(async () => {
          await Promise.resolve()
        })
      }
      expect(screen.getByText('Загружаем данные…')).toBeInTheDocument()

      await act(async () => {
        await vi.advanceTimersByTimeAsync(15_100)
      })

      expect(screen.getByText('Биржу не удалось загрузить')).toBeInTheDocument()
      expect(screen.getAllByText(/Биржа отвечает слишком долго/).length).toBeGreaterThan(0)
      expect(screen.queryByText('Загружаем данные…')).not.toBeInTheDocument()
    } finally {
      vi.useRealTimers()
    }
  })

  it('shows a retry error instead of silently falling back to demo', async () => {
    localStorage.removeItem('lolance_demo')
    let allowInstruments = false
    installMock({ failInstruments: true, allowInstruments: () => allowInstruments })

    await renderAt('/exchange')
    expect(await screen.findByText('Биржу не удалось загрузить', {}, { timeout: 5000 })).toBeInTheDocument()

    allowInstruments = true
    await userEvent.click(screen.getByRole('button', { name: 'Повторить' }))
    expect(await screen.findByText('Лягушонок Пепе', {}, { timeout: 5000 })).toBeInTheDocument()
    expect(screen.queryByText('Демо-котировки')).not.toBeInTheDocument()
  })

  it('opens the meme picker from the tab and navigates to the card', async () => {
    localStorage.setItem('lolance_demo', '1')
    await renderAt('/exchange')

    await userEvent.click(screen.getByRole('button', { name: 'Карточка мема' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog.tagName).toBe('DIALOG')
    const search = within(dialog).getByPlaceholderText('Поиск по названию или тикеру')
    expect(search).toBeInTheDocument()

    await userEvent.type(search, 'кап')
    await userEvent.click(within(dialog).getByRole('button', { name: /Капибара/ }))

    expect(await screen.findByRole('heading', { level: 1, name: 'Капибара' })).toBeInTheDocument()
  })

  it('shows the meme index picker at /exchange/meme', async () => {
    localStorage.setItem('lolance_demo', '1')
    await renderAt('/exchange/meme')

    expect(await screen.findByRole('heading', { level: 1, name: 'Карточка мема' })).toBeInTheDocument()
    expect(screen.getByPlaceholderText('Поиск по названию или тикеру')).toBeInTheDocument()
  })

  it('renders the wallet with demo positions and operations', async () => {
    localStorage.setItem('lolance_demo', '1')
    await renderAt('/wallet')

    expect(await screen.findByRole('heading', { level: 1, name: 'Кошелёк' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: /Мемы в портфеле/ })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Последние сделки' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Активные заявки' })).toBeInTheDocument()
  })

  it('asks for login when the wallet is live but the user is not authenticated', async () => {
    localStorage.removeItem('lolance_demo')
    installMock()

    await renderAt('/wallet')
    expect(await screen.findByRole('heading', { level: 1, name: 'Кошелёк' })).toBeInTheDocument()
    expect(await screen.findByRole('heading', { name: 'Нужен вход' })).toBeInTheDocument()
  })

  it('shows the live top-5 traders leaderboard with balances and X multiple', async () => {
    localStorage.removeItem('lolance_demo')
    installMock()
    await renderAt('/exchange')

    expect(await screen.findByRole('heading', { name: 'Топ трейдеров' })).toBeInTheDocument()
    expect(await screen.findByText('Alice')).toBeInTheDocument()
    expect(document.querySelectorAll('.lb-row')).toHaveLength(5)
    expect(screen.getByText('1,50×')).toBeInTheDocument()
    expect(screen.getByText('+50,0%')).toBeInTheDocument()
    expect(screen.getByText('0,80×')).toBeInTheDocument()
    expect(screen.getByText('−20,0%')).toBeInTheDocument()
  })

  it('draws a real listing-to-current chart when candles are missing', async () => {
    localStorage.removeItem('lolance_demo')
    installMock({ candles: [] })

    await renderAt('/exchange/meme/pepe')
    expect(await screen.findByRole('heading', { level: 1, name: 'Лягушонок Пепе' })).toBeInTheDocument()
    await waitFor(() => {
      const candles = Array.from(document.querySelectorAll('.chart__candle'))
      expect(candles.length).toBeGreaterThanOrEqual(2)
      expect(candles.every((el) => ![...el.attributes].some((attribute) => attribute.value.includes('NaN')))).toBe(true)
    })
    expect(document.querySelectorAll('.chart__wick').length).toBeGreaterThanOrEqual(2)
    expect(screen.queryByText('Данных за выбранный период пока нет.')).not.toBeInTheDocument()
  })

  it('makes the price chart keyboard-operable and keeps the hover legend out of live regions', async () => {
    localStorage.removeItem('lolance_demo')
    const candles = Array.from({ length: 8 }, (_, i) => ({
      ticker: 'PEPE',
      interval: '1m',
      openTime: `2026-12-17T10:0${i}:00Z`,
      open: 14000 + i * 100,
      high: 14500 + i * 100,
      low: 13500 + i * 100,
      close: 14200 + i * 100,
      volume: 10,
      trades: 1,
    }))
    installMock({ candles })

    await renderAt('/exchange/meme/pepe')
    await waitFor(() => {
      expect(document.querySelector('.chart-terminal__legend')).not.toBeNull()
    })
    const plot = document.querySelector('.chart__plot') as HTMLElement
    expect(plot).toHaveAttribute('tabindex', '0')
    expect(plot).toHaveAttribute('role', 'group')
    expect(plot.getAttribute('aria-label')).toMatch(/Управление графиком PEPE/)
    expect(document.querySelector('.chart-terminal__legend')).not.toHaveAttribute('aria-live')
  })

  it('still shows the chart error when candle data cannot be loaded', async () => {
    localStorage.removeItem('lolance_demo')
    installMock({ failCandles: true })

    await renderAt('/exchange/meme/pepe')
    expect(await screen.findByRole('heading', { level: 1, name: 'Лягушонок Пепе' })).toBeInTheDocument()
    expect(await screen.findByText('Candles request failed (500)')).toBeInTheDocument()
  })
})