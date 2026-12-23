import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '@/App'
import { clearCandleCache } from '@/api/marketData'

interface TestInstrument {
  ticker: string
  memeId: string
  status: 'TRADING' | 'DELISTED'
  lastPriceMinor: number
  totalShares: number
  listedAt: string
}

interface TestMeme {
  id: string
  ticker: string
  title: string
  description: string
  imageUrl: string
  contentType: string
  fileSizeBytes: null
  source: string
  sourceChannel: string
  viralityScore: number
  trendPhase: string
  status: string
  tags: string[]
  createdAt: string
  updatedAt: string
}

interface TestOrder {
  orderId: string
  ticker: string
  side: 'BUY' | 'SELL'
  type: 'LIMIT' | 'MARKET'
  quantity: number
  priceMinor: number | null
  filledQuantity: number
  avgFillPriceMinor: number | null
  status: string
  statusReason?: string | null
  createdAt: string
  updatedAt: string
}

const INSTRUMENTS: TestInstrument[] = [
  { ticker: 'AAA', memeId: 'meme-aaa', status: 'TRADING', lastPriceMinor: 15000, totalShares: 1000, listedAt: '2026-12-16T10:00:00Z' },
  { ticker: 'BBB', memeId: 'meme-bbb', status: 'TRADING', lastPriceMinor: 20000, totalShares: 1000, listedAt: '2026-12-16T10:00:00Z' },
]

const MEMES: TestMeme[] = [
  {
    id: 'meme-aaa', ticker: 'AAA', title: 'Альфа', description: 'Первый мем.', imageUrl: '/images/alfa.webp',
    contentType: 'image/webp', fileSizeBytes: null, source: 'STARTER', sourceChannel: 'a',
    viralityScore: 70, trendPhase: 'RISING', status: 'ACTIVE', tags: [],
    createdAt: '2026-12-16T10:00:00Z', updatedAt: '2026-12-16T10:00:00Z',
  },
  {
    id: 'meme-bbb', ticker: 'BBB', title: 'Бета', description: 'Второй мем.', imageUrl: '/images/beta.webp',
    contentType: 'image/webp', fileSizeBytes: null, source: 'STARTER', sourceChannel: 'b',
    viralityScore: 50, trendPhase: 'STABLE', status: 'ACTIVE', tags: [],
    createdAt: '2026-12-16T10:00:00Z', updatedAt: '2026-12-16T10:00:00Z',
  },
]

function candle(ticker: string, close: number) {
  return {
    ticker, interval: '1h', openTime: '2026-12-17T00:00:00Z',
    open: close, high: close, low: close, close, volume: 1, trades: 1,
  }
}

const CANDLES: Record<string, ReturnType<typeof candle>[]> = {
  AAA: [candle('AAA', 100), candle('AAA', 110), candle('AAA', 105)],
  BBB: [candle('BBB', 200), candle('BBB', 180), candle('BBB', 220)],
}

interface MockOptions {
  failInstruments?: number
  holdInstruments?: boolean
  instruments?: TestInstrument[]
  memes?: TestMeme[]
  candlesByTicker?: Record<string, ReturnType<typeof candle>[]>
  failCandle?: (ticker: string, interval: string, call: number) => boolean
  orders?: TestOrder[]
  portfolio?: { balanceMinor: number; reservedMinor: number; positions?: unknown[] }
  placeOrder?: Partial<TestOrder>
  placeHandler?: (input: Record<string, unknown>) => Promise<Response>
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

function installMock(options: MockOptions = {}) {
  const state = {
    instrumentCalls: 0,
    placeCalls: 0,
    placeInputs: [] as Record<string, unknown>[],
    orders: [...(options.orders ?? [])],
    candleCalls: new Map<string, number>(),
  }

  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = String(input)
    const body = init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : {}
    const query = String(body.query ?? '')
    const variables = (body.variables ?? {}) as Record<string, unknown>

    if (url === '/api/me') {
      return json({ playerId: 'player-1', displayName: 'Тестер', kind: 'HUMAN', email: 'tester@example.com' })
    }

    if (url.startsWith('/api/candles/')) {
      const ticker = decodeURIComponent(url.substring('/api/candles/'.length).split('?')[0])
      const interval = new URLSearchParams(url.split('?')[1] ?? '').get('interval') ?? '5m'
      const key = `${ticker}:${interval}`
      const call = (state.candleCalls.get(key) ?? 0) + 1
      state.candleCalls.set(key, call)
      if (options.failCandle?.(ticker, interval, call)) {
        return new Response('{}', { status: 500 })
      }
      return json((options.candlesByTicker ?? CANDLES)[ticker] ?? [])
    }

    if (url === '/api/quotes') return json([])

    if (url === '/graphql') {
      const knownMemes = options.memes ?? MEMES
      const holdings = options.portfolio ?? { balanceMinor: 100000, reservedMinor: 0, positions: [] }
      const portfolio = {
        playerId: 'player-1',
        displayName: 'Тестер',
        balanceMinor: holdings.balanceMinor,
        reservedMinor: holdings.reservedMinor,
        positions: holdings.positions ?? [],
      }
      const orderBook = {
        ticker: 'AAA',
        lastPriceMinor: 15000,
        bids: [],
        asks: [],
        asOf: '2026-12-17T10:00:00Z',
      }
      if (query.includes('GetInstruments')) {
        state.instrumentCalls += 1
        if (options.holdInstruments) return new Promise<Response>(() => {})
        if (state.instrumentCalls <= (options.failInstruments ?? 0)) {
          return new Response('{}', { status: 500 })
        }
        const instruments = (options.instruments ?? INSTRUMENTS).map((instrument) => ({
          ...instrument,
          meme: knownMemes.find((meme) => meme.ticker === instrument.ticker || meme.id === instrument.memeId) ?? null,
          marketQuote: {
            ticker: instrument.ticker,
            lastPriceMinor: instrument.lastPriceMinor,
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
            initialPriceMinor: instrument.lastPriceMinor,
          },
        }))
        return json({ data: { instruments } })
      }
      if (query.includes('GetMarketQuotes')) {
        return json({ data: { marketQuotes: [] } })
      }
      if (query.includes('GetMemesBatch')) {
        const requested = Array.isArray(variables.tickers) ? (variables.tickers as string[]) : []
        const memes = requested.length ? knownMemes.filter((m) => requested.includes(m.ticker)) : knownMemes
        return json({ data: { memesBatch: memes } })
      }
      if (query.includes('GetMarketSeriesBatch')) {
        const tickers = Array.isArray(variables.tickers) ? (variables.tickers as string[]) : []
        const interval = String(variables.interval ?? '1m')
        const byTicker = options.candlesByTicker ?? CANDLES
        const failedTicker = tickers.find((ticker) => {
          const key = `${ticker}:${interval}`
          const call = (state.candleCalls.get(key) ?? 0) + 1
          return options.failCandle?.(ticker, interval, call) ?? false
        })
        if (failedTicker) {
          return json({
            errors: [{ message: 'Candles request failed (500)', extensions: { status: 500 } }],
          })
        }
        const series = tickers.map((ticker) => {
          const key = `${ticker}:${interval}`
          state.candleCalls.set(key, (state.candleCalls.get(key) ?? 0) + 1)
          return { ticker, interval, indicative: false, candles: byTicker[ticker] ?? [] }
        })
        return json({ data: { marketSeriesBatch: series } })
      }
      if (query.includes('GetMarketSeries')) {
        const ticker = String(variables.ticker ?? '')
        const interval = String(variables.interval ?? '1m')
        const key = `${ticker}:${interval}`
        const call = (state.candleCalls.get(key) ?? 0) + 1
        state.candleCalls.set(key, call)
        if (options.failCandle?.(ticker, interval, call)) {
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
              candles: (options.candlesByTicker ?? CANDLES)[ticker] ?? [],
            },
          },
        })
      }
      if (query.includes('GetAccountSummary')) {
        return json({
          data: {
            accountSummary: {
              portfolio,
              orders: state.orders,
              trades: [],
            },
          },
        })
      }
      if (query.includes('GetTickerLive')) {
        return json({
          data: {
            tickerLive: {
              ticker: String(variables.ticker ?? 'AAA'),
              orderBook,
              trades: [],
            },
          },
        })
      }
      if (query.includes('GetMyOrders')) {
        return json({ data: { myOrders: state.orders } })
      }
      if (query.includes('GetTrades')) {
        return json({ data: { trades: [] } })
      }
      if (query.includes('GetPortfolio')) {
        return json({ data: { portfolio } })
      }
      if (query.includes('GetOrderBook')) {
        return json({ data: { orderBook } })
      }
      if (query.includes('PlaceOrder')) {
        state.placeCalls += 1
        const placeInput = (variables.input ?? {}) as Record<string, unknown>
        state.placeInputs.push(placeInput)
        if (options.placeHandler) {
          return options.placeHandler(placeInput)
        }
        const order: TestOrder = {
          orderId: `order-${state.placeCalls}`,
          ticker: String(placeInput.ticker ?? 'AAA'),
          side: (placeInput.side as 'BUY' | 'SELL') ?? 'BUY',
          type: (placeInput.type as 'LIMIT' | 'MARKET') ?? 'LIMIT',
          quantity: Number(placeInput.quantity ?? 1),
          priceMinor: (placeInput.priceMinor as number | null | undefined) ?? null,
          filledQuantity: 0,
          avgFillPriceMinor: null,
          status: 'OPEN',
          statusReason: null,
          createdAt: '2026-12-17T10:00:00Z',
          updatedAt: '2026-12-17T10:00:00Z',
          ...options.placeOrder,
        }
        state.orders = [order, ...state.orders]
        return json({ data: { placeOrder: order } })
      }
      return json({ data: {} })
    }

    return json({})
  })

  return state
}

function signIn() {
  localStorage.setItem('lolance_auth_token', 'test-token')
  localStorage.setItem(
    'lolance_auth_user',
    JSON.stringify({ playerId: 'player-1', email: 'tester@example.com', displayName: 'Тестер' }),
  )
}

const renderAt = (path: string) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )

beforeEach(() => {
  clearCandleCache()
  localStorage.clear()
  sessionStorage.clear()
})

afterEach(() => {
  vi.restoreAllMocks()
  clearCandleCache()
  localStorage.clear()
  sessionStorage.clear()
})

describe('WP-3: catalog lifecycle and real charts', () => {
  it('recovers after a transient catalog error without a manual reload', async () => {
    const state = installMock({ failInstruments: 1 })
    renderAt('/exchange')

    expect(await screen.findByText('Альфа', {}, { timeout: 3000 })).toBeInTheDocument()
    expect(state.instrumentCalls).toBe(2)
    expect(screen.queryByText('Демо-котировки')).not.toBeInTheDocument()
  })

  it('shows the cached real catalog immediately while the background refresh is still pending', async () => {
    sessionStorage.setItem(
      'lolance_exchange_catalog_v1',
      JSON.stringify({
        version: 2,
        savedAt: Date.now(),
        instruments: [
          {
            id: 'aaa',
            ticker: 'AAA',
            memeId: 'meme-aaa',
            name: 'Мем из кэша',
            price: 150,
            change24h: 1.5,
            series: [],
            status: 'TRADING',
          },
        ],
      }),
    )
    const state = installMock({ holdInstruments: true })
    renderAt('/exchange')

    expect(await screen.findByText('Мем из кэша')).toBeInTheDocument()
    expect(state.instrumentCalls).toBe(1)
    expect(screen.queryByText('Демо-котировки')).not.toBeInTheDocument()
    expect(document.querySelector('.skeleton')).toBeNull()
  })

  it('renders different real sparklines for different tickers', async () => {
    installMock()
    renderAt('/exchange')

    expect(await screen.findByText('Альфа')).toBeInTheDocument()
    await waitFor(() => {
      expect(document.querySelectorAll('.sparkline path')).toHaveLength(2)
    })
    const paths = Array.from(document.querySelectorAll('.sparkline path')).map((path) => path.getAttribute('d'))
    expect(paths[0]).toBeTruthy()
    expect(paths[1]).toBeTruthy()
    expect(paths[0]).not.toBe(paths[1])
  })

  it('renders a real sparkline for memes without any trades yet', async () => {
    installMock({ candlesByTicker: { AAA: [], BBB: [] } })
    renderAt('/exchange')

    expect(await screen.findByText('Альфа')).toBeInTheDocument()
    await waitFor(() => {
      expect(document.querySelectorAll('.sparkline path')).toHaveLength(2)
    })
    expect(document.querySelectorAll('.sparkline--empty')).toHaveLength(0)
  })

  it('shows a chart error and retries the chart request itself', async () => {
    installMock({
      failCandle: (ticker, interval, call) => ticker === 'AAA' && interval === '1m' && call === 1,
      candlesByTicker: {
        ...CANDLES,
        AAA: [candle('AAA', 100), candle('AAA', 150)],
      },
    })
    renderAt('/exchange/meme/aaa')

    expect(await screen.findByText('Candles request failed (500)')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Повторить' }))
    await waitFor(() => {
      expect(document.querySelectorAll('.chart__candle').length).toBeGreaterThanOrEqual(2)
    })
    expect(document.querySelectorAll('.chart__wick').length).toBeGreaterThanOrEqual(2)
  })
})

describe('Market pagination', () => {
  const pagedInstruments: TestInstrument[] = Array.from({ length: 12 }, (_, index) => {
    const number = String(index + 1).padStart(2, '0')
    return {
      ticker: `T${number}`,
      memeId: `meme-${number}`,
      status: 'TRADING',
      lastPriceMinor: 1000 + index,
      totalShares: 1000,
      listedAt: '2026-12-16T10:00:00Z',
    }
  })

  const pagedMemes: TestMeme[] = pagedInstruments.map((instrument, index) => {
    const number = String(index + 1).padStart(2, '0')
    return {
      id: instrument.memeId,
      ticker: instrument.ticker,
      title: `Мем ${number}`,
      description: `Описание ${number}`,
      imageUrl: `/images/meme-${number}.webp`,
      contentType: 'image/webp',
      fileSizeBytes: null,
      source: 'STARTER',
      sourceChannel: 'test',
      viralityScore: 50,
      trendPhase: 'STABLE',
      status: 'ACTIVE',
      tags: [],
      createdAt: '2026-12-16T10:00:00Z',
      updatedAt: '2026-12-16T10:00:00Z',
    }
  })

  it('shows one page of quotes, switches pages and loads sparklines only for the visible page', async () => {
    const state = installMock({ instruments: pagedInstruments, memes: pagedMemes, candlesByTicker: {} })
    renderAt('/exchange')

    expect(
      await screen.findByText('Показано 1–10 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()
    const table = screen.getByRole('table')
    expect(within(table).getByText('Мем 01')).toBeInTheDocument()
    expect(within(table).getByText('Мем 10')).toBeInTheDocument()
    expect(within(table).queryByText('Мем 11')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Предыдущая страница' })).toBeDisabled()

    await waitFor(() => expect(state.candleCalls.has('T01:1h')).toBe(true))
    expect(state.candleCalls.has('T11:1h')).toBe(false)
    expect(state.candleCalls.has('T12:1h')).toBe(false)

    await userEvent.click(screen.getByRole('button', { name: 'Страница 2' }))
    expect(
      await screen.findByText('Показано 11–12 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()
    expect(within(table).getByText('Мем 11')).toBeInTheDocument()
    expect(within(table).getByText('Мем 12')).toBeInTheDocument()
    expect(within(table).queryByText('Мем 01')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Следующая страница' })).toBeDisabled()
    await waitFor(() => expect(state.candleCalls.has('T11:1h')).toBe(true))

    await userEvent.click(screen.getByRole('button', { name: 'Предыдущая страница' }))
    expect(
      await screen.findByText('Показано 1–10 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Страница 1' })).toHaveAttribute('aria-current', 'page')
  })

  it('resets to the first page when search or page size changes', async () => {
    installMock({ instruments: pagedInstruments, memes: pagedMemes, candlesByTicker: {} })
    renderAt('/exchange?page=2')

    expect(
      await screen.findByText('Показано 11–12 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()

    await userEvent.type(screen.getByPlaceholderText('Поиск мема'), 'T')
    expect(
      await screen.findByText('Показано 1–10 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()
    const table = screen.getByRole('table')
    expect(within(table).getByText('Мем 01')).toBeInTheDocument()
    expect(within(table).queryByText('Мем 11')).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Мемов на странице' }))
    await userEvent.click(await screen.findByRole('option', { name: 'По 20' }))
    expect(
      await screen.findByText('Показано 1–12 из 12 мемов · Биржевые котировки'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Страницы котировок' })).not.toBeInTheDocument()
  })
})

describe('WP-4: orders and trade UX', () => {
  it('defaults live orders to a prefilled LIMIT order and sends the expected payload', async () => {
    signIn()
    const state = installMock({ placeOrder: { status: 'OPEN' } })
    renderAt('/exchange/trade')

    const typeSelect = await screen.findByLabelText('Тип заявки')
    expect(typeSelect).toHaveValue('limit')
    expect(screen.getByLabelText('Лимитная цена, М')).toHaveValue('150')
    expect(await screen.findByText('1 000,00 М')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /Купить AAA/ }))
    expect(await screen.findByText('Заявка размещена')).toBeInTheDocument()
    expect(state.placeInputs).toHaveLength(1)
    expect(state.placeInputs[0]).toMatchObject({
      ticker: 'AAA',
      side: 'BUY',
      type: 'LIMIT',
      quantity: 5,
      priceMinor: 15000,
    })
    expect(typeof state.placeInputs[0].idempotencyKey).toBe('string')
  })

  it('shows a rejected market order as rejected with the backend reason', async () => {
    signIn()
    const state = installMock({
      placeOrder: { status: 'REJECTED', statusReason: 'MARKET_NO_LIQUIDITY' },
    })
    renderAt('/exchange/trade')

    await screen.findByText('1 000,00 М')
    await userEvent.selectOptions(await screen.findByLabelText('Тип заявки'), 'market')
    await userEvent.click(screen.getByRole('button', { name: /Купить AAA/ }))

    expect(await screen.findByText('Заявка отклонена')).toBeInTheDocument()
    expect(screen.queryByText('Заявка размещена')).not.toBeInTheDocument()
    expect(screen.getAllByText(/Нет встречных заявок/).length).toBeGreaterThan(0)
    expect(state.placeInputs[0]).toMatchObject({ side: 'BUY', type: 'MARKET', priceMinor: null })
  })

  it('shows all order statuses, their reasons and filters them', async () => {
    signIn()
    const base = {
      ticker: 'AAA',
      side: 'BUY' as const,
      type: 'LIMIT' as const,
      quantity: 5,
      priceMinor: 15000,
      filledQuantity: 0,
      avgFillPriceMinor: null,
      createdAt: '2026-12-17T10:00:00Z',
      updatedAt: '2026-12-17T10:00:00Z',
    }
    installMock({
      orders: [
        { ...base, orderId: 'open-1', status: 'OPEN', statusReason: null },
        { ...base, orderId: 'filled-1', status: 'FILLED', filledQuantity: 5, avgFillPriceMinor: 15000 },
        {
          ...base,
          orderId: 'rejected-1',
          type: 'MARKET',
          priceMinor: null,
          status: 'REJECTED',
          statusReason: 'MARKET_NO_LIQUIDITY',
        },
      ],
    })
    renderAt('/exchange/orders')

    expect(await screen.findByText('Отклонена')).toBeInTheDocument()
    expect(screen.getByText('Исполнена')).toBeInTheDocument()
    expect(screen.getAllByText(/Нет встречных заявок/).length).toBeGreaterThan(0)
    expect(screen.getAllByRole('button', { name: /Отменить/ })).toHaveLength(1)

    await userEvent.click(screen.getByRole('button', { name: 'Статус' }))
    await userEvent.click(await screen.findByRole('option', { name: 'Отклонённые' }))
    expect(screen.getByText('Отклонена')).toBeInTheDocument()
    expect(screen.queryByText('Исполнена')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Отменить/ })).not.toBeInTheDocument()
  })

  it('explains and blocks a sell when there are no available units', async () => {
    signIn()
    const state = installMock()
    renderAt('/exchange/trade')

    await screen.findByText('1 000,00 М')
    await userEvent.click(screen.getByRole('button', { name: 'Продать' }))

    expect(screen.getByText(/Нет доступных мемов AAA для продажи/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Продать AAA/ })).toBeDisabled()
    expect(state.placeCalls).toBe(0)
  })

  it('does not claim there are no memes after all owned units are listed for sale', async () => {
    signIn()
    const portfolio = {
      balanceMinor: 100000,
      reservedMinor: 0,
      positions: [{ ticker: 'AAA', quantity: 5, reservedQuantity: 0, avgPriceMinor: 10000 }],
    }
    installMock({
      portfolio,
      placeHandler: async (input) => {
        portfolio.positions[0].reservedQuantity = Number(input.quantity ?? 0)
        return json({
          data: {
            placeOrder: {
              orderId: 'sell-1',
              ticker: 'AAA',
              side: 'SELL',
              type: 'LIMIT',
              quantity: 5,
              priceMinor: 15000,
              filledQuantity: 0,
              avgFillPriceMinor: null,
              status: 'OPEN',
              statusReason: null,
              createdAt: '2026-12-17T10:00:00Z',
              updatedAt: '2026-12-17T10:00:00Z',
            },
          },
        })
      },
    })
    renderAt('/exchange/trade')

    await screen.findByRole('button', { name: /Купить AAA/ })
    await userEvent.click(screen.getByRole('button', { name: 'Продать' }))
    await userEvent.click(await screen.findByRole('button', { name: /Продать AAA/ }))

    expect(await screen.findByText(/Заявка размещена: продажа 5 AAA/)).toBeInTheDocument()
    expect(screen.queryByText(/Нет доступных мемов/)).not.toBeInTheDocument()
    expect(screen.getByText(/уже выставлены на продажу/)).toBeInTheDocument()
  })

  it('submits only once while a placement request is in flight', async () => {
    signIn()
    let resolvePlace!: (response: Response) => void
    const pending = new Promise<Response>((resolve) => {
      resolvePlace = resolve
    })
    const state = installMock({ placeHandler: () => pending })
    renderAt('/exchange/trade')

    await screen.findByText('1 000,00 М')
    const button = screen.getByRole('button', { name: /Купить AAA/ })
    await userEvent.click(button)
    await waitFor(() => expect(state.placeCalls).toBe(1))
    expect(button).toBeDisabled()
    fireEvent.click(button)
    expect(state.placeCalls).toBe(1)

    resolvePlace(
      json({
        data: {
          placeOrder: {
            orderId: 'order-1', ticker: 'AAA', side: 'BUY', type: 'LIMIT', quantity: 5,
            priceMinor: 15000, filledQuantity: 0, avgFillPriceMinor: null, status: 'OPEN',
            statusReason: null, createdAt: '2026-12-17T10:00:00Z', updatedAt: '2026-12-17T10:00:00Z',
          },
        },
      }),
    )
    expect(await screen.findByText('Заявка размещена')).toBeInTheDocument()
  })
})
