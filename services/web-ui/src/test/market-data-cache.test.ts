import { afterEach, describe, expect, it, vi } from 'vitest'
import { clearCandleCache, fetchCandles, fetchCandlesCached } from '@/api/marketData'

function candle(ticker: string, close: number) {
  return {
    ticker, interval: '5m', openTime: '2026-12-17T00:00:00Z',
    open: close, high: close, low: close, close, volume: 1, trades: 1,
  }
}

afterEach(() => {
  clearCandleCache()
  vi.restoreAllMocks()
})

describe('marketData candle cache', () => {
  it('deduplicates concurrent requests and caches the result by ticker/interval/limit', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      const ticker = decodeURIComponent(url.substring('/api/candles/'.length).split('?')[0])
      return new Response(JSON.stringify([candle(ticker, 100), candle(ticker, 110)]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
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
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      active += 1
      maxActive = Math.max(maxActive, active)
      await new Promise((resolve) => setTimeout(resolve, 15))
      active -= 1
      const ticker = decodeURIComponent(String(input).substring('/api/candles/'.length).split('?')[0])
      return new Response(JSON.stringify([candle(ticker, 100), candle(ticker, 110)]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    })

    await Promise.all(Array.from({ length: 8 }, (_, index) => fetchCandles(`T${index}`, '5m', 96)))

    expect(maxActive).toBeLessThanOrEqual(4)
    expect(maxActive).toBeGreaterThan(1)
  })
})
