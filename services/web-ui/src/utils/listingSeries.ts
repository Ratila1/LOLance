import type { CandleDto } from '@/api/marketData'

export interface ListingSeriesSource {
  ticker: string
  price: number
  change24h: number
  listedAt?: string
}

export type ListingBaselineMode = '24h' | 'listing'

export interface ListingSeriesOptions {
  mode?: ListingBaselineMode
  windowMs?: number
  now?: number
}

const TWENTY_FOUR_HOURS_MS = 24 * 60 * 60 * 1000
const round2 = (value: number) => Math.round(value * 100) / 100
const toMinor = (value: number) => Math.round(round2(value) * 100)

const parsedTime = (iso: string | undefined): number => {
  if (!iso) return Number.NaN
  const value = Date.parse(iso)
  return Number.isFinite(value) ? value : Number.NaN
}

const intervalToMs = (interval: string): number => {
  switch (interval) {
    case '1m':
      return 60_000
    case '5m':
      return 5 * 60_000
    case '15m':
      return 15 * 60_000
    case '1h':
      return 60 * 60_000
    case '4h':
      return 4 * 60 * 60_000
    case '1d':
      return 24 * 60 * 60_000
    default:
      return 60 * 60_000
  }
}

const syntheticPoint = (ticker: string, interval: string, openTime: string, priceMinor: number): CandleDto => ({
  ticker,
  interval,
  openTime,
  open: priceMinor,
  high: priceMinor,
  low: priceMinor,
  close: priceMinor,
  volume: 0,
  trades: 0,
})

export function listingBaselineMinor(price: number, change24h: number): number {
  if (!Number.isFinite(price) || price <= 0) return 0
  const factor = 1 + (Number.isFinite(change24h) ? change24h : 0) / 100
  if (!Number.isFinite(factor) || Math.abs(factor) < 1e-6) return toMinor(price)
  const base = price / factor
  return Number.isFinite(base) && base > 0 ? toMinor(base) : toMinor(price)
}

export function withListingBaseline(
  candles: CandleDto[],
  source: ListingSeriesSource,
  options: ListingSeriesOptions = {},
): CandleDto[] {
  const result = Array.isArray(candles) ? [...candles] : []
  const now = options.now ?? Date.now()
  const windowMs = options.windowMs ?? TWENTY_FOUR_HOURS_MS
  const mode = options.mode ?? '24h'
  const windowStart = now - windowMs
  const current = toMinor(source.price)
  const baseline = listingBaselineMinor(source.price, source.change24h)

  if (result.length === 0) {
    if (baseline <= 0) return result
    return [
      syntheticPoint(source.ticker, 'listing', source.listedAt ?? new Date(0).toISOString(), baseline),
      syntheticPoint(source.ticker, 'spot', new Date(now).toISOString(), current),
    ]
  }

  if (baseline <= 0) return result

  const first = result[0]
  const firstMs = parsedTime(first.openTime)
  const intervalMs = intervalToMs(first.interval)
  const listedMs = parsedTime(source.listedAt)
  const firstLow = Math.min(first.low, first.open, first.close)
  const firstHigh = Math.max(first.high, first.open, first.close)
  const scaleMatches = firstHigh > 0 && baseline <= firstHigh * 20 && baseline >= firstLow / 20
  const firstCloseIsBaseline = Math.abs(first.close - baseline)
    <= Math.max(0.5, Math.min(first.close, baseline) * 0.0005)
  const withinWindow = Number.isFinite(firstMs) && firstMs >= windowStart - intervalMs
  const afterListing = !Number.isFinite(listedMs) || !Number.isFinite(firstMs) || firstMs >= listedMs - intervalMs
  const listingIsReference = mode === '24h'
    || (Number.isFinite(listedMs) && listedMs > windowStart && listedMs > now - TWENTY_FOUR_HOURS_MS)
  const canPrepend = scaleMatches && withinWindow && afterListing && !firstCloseIsBaseline && listingIsReference

  if (canPrepend) {
    const baselineTime = mode === '24h' && Number.isFinite(listedMs) && listedMs > windowStart
      ? Math.min(listedMs, firstMs)
      : mode === 'listing' && Number.isFinite(listedMs)
        ? Math.min(listedMs, firstMs)
        : windowStart
    result.unshift(syntheticPoint(source.ticker, 'listing', new Date(baselineTime).toISOString(), baseline))
    return result
  }

  return result
}