import { describe, expect, it } from 'vitest'
import type { CandleDto } from '@/api/marketData'
import { listingBaselineMinor, withListingBaseline } from '@/utils/listingSeries'
import { axisTicks } from '@/data/series'

const trade = (openTime: string, close: number): CandleDto => ({
  ticker: 'PIN-001',
  interval: '5m',
  openTime,
  open: close,
  high: close,
  low: close,
  close,
  volume: 100,
  trades: 1,
})

describe('listing baseline series', () => {
  it('recovers the listing price from the current price and change', () => {
    expect(listingBaselineMinor(9.01, -9.9)).toBe(1000)
    expect(listingBaselineMinor(10, 0)).toBe(1000)
    expect(listingBaselineMinor(0, -9.9)).toBe(0)
  })

  it('prepends the listing price so a single trade is no longer flat', () => {
    const series = withListingBaseline([trade('2026-12-18T07:05:00Z', 901)], {
      ticker: 'PIN-001',
      price: 9.01,
      change24h: -9.9,
      listedAt: '2026-12-17T12:19:00Z',
    }, { now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series.map((candle) => candle.close)).toEqual([1000, 901])
    expect(series[0].interval).toBe('listing')
  })

  it('builds a two-point series for a meme that has no trades', () => {
    const series = withListingBaseline([], {
      ticker: 'PIN-002',
      price: 10,
      change24h: 0,
      listedAt: '2026-12-17T12:19:00Z',
    }, { now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series).toHaveLength(2)
    expect(series.map((candle) => candle.close)).toEqual([1000, 1000])
    expect(axisTicks(series.map((candle) => candle.close / 100)).bottom).toBeLessThan(10)
  })

  it('does not prepend a listing price inconsistent with the candle scale', () => {
    const series = withListingBaseline([trade('2026-12-18T00:00:00Z', 100)], {
      ticker: 'AAA',
      price: 150,
      change24h: 0,
      listedAt: '2026-12-17T12:19:00Z',
    }, { now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series.map((candle) => candle.close)).toEqual([100])
  })

  it('does not duplicate a candle that already covers the listing moment', () => {
    const series = withListingBaseline([trade('2026-12-17T12:19:00Z', 1000)], {
      ticker: 'PIN-002',
      price: 10,
      change24h: 0,
      listedAt: '2026-12-17T12:19:00Z',
    }, { now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series).toHaveLength(1)
    expect(series[0].interval).toBe('5m')
  })

  it('prepends when the first candle opens at the listing price but closes lower', () => {
    const series = withListingBaseline([{
      ticker: 'PIN-001',
      interval: '5m',
      openTime: '2026-12-18T07:05:00Z',
      open: 1000,
      high: 1000,
      low: 901,
      close: 901,
      volume: 10,
      trades: 1,
    }], {
      ticker: 'PIN-001',
      price: 9.01,
      change24h: -9.9,
      listedAt: '2026-12-17T12:19:00Z',
    }, { now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series.map((candle) => candle.close)).toEqual([1000, 901])
  })

  it('prepends when the only candle starts before the listing inside its bucket', () => {
    const series = withListingBaseline([trade('2026-12-18T07:05:00Z', 901)], {
      ticker: 'PIN-001',
      price: 9.01,
      change24h: -9.9,
      listedAt: '2026-12-18T07:05:30Z',
    }, { now: Date.parse('2026-12-18T07:20:00Z') })

    expect(series.map((candle) => candle.close)).toEqual([1000, 901])
    expect(series[0].interval).toBe('listing')
  })

  it('does not inject the 24h reference into an older window', () => {
    const series = withListingBaseline(
      [trade('2026-12-15T00:00:00Z', 900), trade('2026-12-15T01:00:00Z', 900)],
      {
        ticker: 'OLD',
        price: 9,
        change24h: -10,
        listedAt: '2026-12-10T00:00:00Z',
      },
      { now: Date.parse('2026-12-18T08:00:00Z') },
    )

    expect(series).toHaveLength(2)
  })

  it('keeps a single candle without inventing a 24h baseline for longer ranges', () => {
    const series = withListingBaseline([trade('2026-12-18T07:00:00Z', 901)], {
      ticker: 'PIN-001',
      price: 9.02,
      change24h: -9.9,
      listedAt: '2026-12-17T12:19:00Z',
    }, { mode: 'listing', windowMs: 60 * 60_000, now: Date.parse('2026-12-18T07:20:00Z') })

    expect(series).toHaveLength(1)
    expect(series[0].close).toBe(901)
  })

  it('prepends the listing price to a 7d chart for a meme younger than a day', () => {
    const series = withListingBaseline([trade('2026-12-18T07:05:00Z', 901)], {
      ticker: 'PIN-001',
      price: 9.01,
      change24h: -9.9,
      listedAt: '2026-12-17T12:19:00Z',
    }, { mode: 'listing', windowMs: 7 * 24 * 60 * 60_000, now: Date.parse('2026-12-18T08:00:00Z') })

    expect(series.map((candle) => candle.close)).toEqual([1000, 901])
  })

  it('does not use the 24h reference as a listing baseline for an older meme', () => {
    const series = withListingBaseline(
      [trade('2026-12-15T12:00:00Z', 950), trade('2026-12-18T07:00:00Z', 900)],
      {
        ticker: 'OLD3',
        price: 9,
        change24h: -10,
        listedAt: '2026-12-15T12:00:00Z',
      },
      { mode: 'listing', windowMs: 7 * 24 * 60 * 60_000, now: Date.parse('2026-12-18T08:00:00Z') },
    )

    expect(series.map((candle) => candle.close)).toEqual([950, 900])
  })
})
