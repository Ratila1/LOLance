import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '@/App'
import { clearCandleCache } from '@/api/marketData'

const PIN_INSTRUMENT = {
  ticker: 'PIN-031',
  memeId: 'meme-pin-031',
  status: 'TRADING' as const,
  lastPriceMinor: 1000,
  totalShares: 10000,
  listedAt: '2026-12-21T08:22:37Z',
}

const PIN_MEME = {
  id: 'meme-pin-031',
  ticker: 'PIN-031',
  title: 'Дерзкий лев',
  description: 'Лев спрашивает «И чо?».',
  imageUrl: '/images/pin-031.webp',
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
}

const FAIR_SERIES = [
  { ticker: 'PIN-031', interval: '1m', openTime: '2026-12-21T08:22:00Z', open: 900, high: 1200, low: 900, close: 1200, volume: 0, trades: 0 },
  { ticker: 'PIN-031', interval: '1m', openTime: '2026-12-21T08:23:00Z', open: 1200, high: 1850, low: 1200, close: 1850, volume: 0, trades: 0 },
  { ticker: 'PIN-031', interval: '1m', openTime: '2026-12-21T08:24:00Z', open: 1850, high: 2443, low: 1850, close: 2443, volume: 0, trades: 0 },
]

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

function installFairPriceMock(options: {
  bids?: { priceMinor: number; quantity: number }[]
  asks?: { priceMinor: number; quantity: number }[]
} = {}) {
  let seriesCalls = 0
  const fairQuote = {
    ticker: 'PIN-031',
    lastPriceMinor: 1000,
    change1mPct: 0,
    change15mPct: 0,
    change24hPct: 0,
    volume15m: 0,
    asOf: '2026-12-21T08:25:00Z',
    fairPriceMinor: 2443,
    fairChange1mPct: 2.1,
    fairChange15mPct: 120.5,
    fairChange24hPct: 171.4,
    hasTrades: false,
    initialPriceMinor: 1000,
  }
  const orderBook = {
    ticker: 'PIN-031',
    lastPriceMinor: 1000,
    bids: options.bids ?? [{ priceMinor: 2415, quantity: 100 }],
    asks: options.asks ?? [{ priceMinor: 2417, quantity: 100 }],
    asOf: '2026-12-21T08:25:00Z',
  }
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = String(input)
    const body = init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : {}
    const query = String(body.query ?? '')
    const variables = (body.variables ?? {}) as Record<string, unknown>

    if (url === '/graphql') {
      if (query.includes('GetInstruments')) {
        return json({
          data: {
            instruments: [
              {
                ...PIN_INSTRUMENT,
                meme: PIN_MEME,
                marketQuote: fairQuote,
              },
            ],
          },
        })
      }
      if (query.includes('GetMarketQuotes')) return json({ data: { marketQuotes: [fairQuote] } })
      if (query.includes('GetMemesBatch')) return json({ data: { memesBatch: [PIN_MEME] } })
      if (query.includes('GetMarketSeriesBatch')) {
        const tickers = Array.isArray(variables.tickers) ? (variables.tickers as string[]) : []
        if (tickers.includes('PIN-031')) seriesCalls += 1
        return json({
          data: {
            marketSeriesBatch: tickers.map((ticker) => ({
              ticker,
              interval: String(variables.interval ?? '1m'),
              indicative: true,
              candles: FAIR_SERIES,
            })),
          },
        })
      }
      if (query.includes('GetMarketSeries')) {
        seriesCalls += 1
        return json({
          data: {
            marketSeries: {
              ticker: String(variables.ticker ?? 'PIN-031'),
              interval: String(variables.interval ?? '1m'),
              indicative: true,
              candles: FAIR_SERIES,
            },
          },
        })
      }
      if (query.includes('GetTrades')) return json({ data: { trades: [] } })
      if (query.includes('GetTickerLive')) {
        return json({
          data: {
            tickerLive: {
              ticker: 'PIN-031',
              orderBook,
              trades: [],
            },
          },
        })
      }
      if (query.includes('GetOrderBook')) return json({ data: { orderBook } })
      return json({ data: {} })
    }

    return json({})
  })

  return { getSeriesCalls: () => seriesCalls }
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

describe('live fair prices without executed trades', () => {
  it('shows fair price, percentage change and indicative sparkline on /exchange', async () => {
    const mock = installFairPriceMock()
    renderAt('/exchange')

    expect(await screen.findByText('Дерзкий лев')).toBeInTheDocument()
    expect(screen.getAllByText('24,43 М').length).toBeGreaterThan(0)
    expect(screen.getAllByText('+171,4%').length).toBeGreaterThan(0)
    await waitFor(() => expect(mock.getSeriesCalls()).toBeGreaterThan(0))
    await waitFor(() => {
      expect(document.querySelectorAll('.sparkline path').length).toBeGreaterThan(0)
    })
  })

  it('uses the live order book midpoint and fair-price candles on /exchange/meme/:id', async () => {
    const mock = installFairPriceMock({
      bids: [{ priceMinor: 2415, quantity: 100 }],
      asks: [{ priceMinor: 2417, quantity: 100 }],
    })
    renderAt('/exchange/meme/pin-031')

    expect(await screen.findByRole('heading', { level: 1, name: 'Дерзкий лев' })).toBeInTheDocument()
    await waitFor(() => {
      expect(document.querySelector('.chart__value')?.textContent?.replace(/\s+/g, ' ')).toBe('24,16 М')
    })
    await waitFor(() => {
      expect(mock.getSeriesCalls()).toBeGreaterThan(0)
      expect(document.querySelectorAll('.chart__candle').length).toBeGreaterThan(2)
    })
    expect(screen.getAllByText(/MM \/ хайп/).length).toBeGreaterThan(0)
    expect(screen.queryByText('10,00 М')).not.toBeInTheDocument()
  })
})
