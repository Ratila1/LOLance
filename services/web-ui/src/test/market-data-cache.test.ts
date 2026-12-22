import { afterEach, describe, expect, it, vi } from 'vitest'
import { clearCandleCache, fetchCandles, fetchCandlesCached } from '@/api/marketData'

function candle(ticker: string, close: number, interval = '5m') {
  return {
    ticker, interval, openTime: '2026-12-17T00:00:00Z',
    open: close, high: close, low: close, close, volume: 1, trades: 1,
  }
}

function parseGraphQLRequest(init?: RequestInit) {
  const body = init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : {}
  return {
    query: String(body.query ?? ''),
    variables: (body.variables ?? {}) as Record<string, unknown>,
  }
}

function seriesResponse(ticker: string, interval: string, candles: unknown[]) {
  return new Response(
    JSON.stringify({
      data: {
        marketSeries: { ticker, interval, indicative: false, candles },
      },
    }),
    {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    },
  )
}

afterEach(() => {
  clearCandleCache()
  vi.restoreAllMocks()
})

describe('marketData candle cache', () => {
  it('deduplicates concurrent requests and caches the result by ticker/interval/limit', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      const { variables } = parseGraphQLRequest(init)
      const ticker = String(variables.ticker ?? '')
      const interval = String(variables.interval ?? '5m')
      return seriesResponse(ticker, interval, [candle(ticker, 100, interval), candle(ticker, 110, interval)])
    })

    const [first, second] = await Promise.all([
      fetchCandlesCached('AAA', '5m', 96),
      fetchCandlesCached('AAA', '5m', 96),
    ])
    expect(first).toEqual(second)
    expect(fetchMock).toHaveBeenCalledTimes(1)

    await fetchCandlesCached('AAA', '5m', 96)
    expect(fetchMock).toHaveBeenCalledTimes(1)

    await fetchCandlesCached('AAA', '5m', 96, undefined, { force: true })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('limits simultaneous candle requests to four', async () => {
    let active = 0
    let maxActive = 0
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      active += 1
      maxActive = Math.max(maxActive, active)
      await new Promise((resolve) => setTimeout(resolve, 15))
      active -= 1
      const { variables } = parseGraphQLRequest(init)
      const ticker = String(variables.ticker ?? '')
      const interval = String(variables.interval ?? '5m')
      return seriesResponse(ticker, interval, [candle(ticker, 100, interval), candle(ticker, 110, interval)])
    })

    await Promise.all(Array.from({ length: 8 }, (_, index) => fetchCandles(`T${index}`, '5m', 96)))

    expect(maxActive).toBeLessThanOrEqual(4)
    expect(maxActive).toBeGreaterThan(1)
  })
})
