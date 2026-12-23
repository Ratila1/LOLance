import { graphqlRequest } from './graphql'

export interface CandleDto {
  ticker: string
  interval: string
  openTime: string
  open: number
  high: number
  low: number
  close: number
  volume: number
  trades: number
}

export interface MarketSeriesDto {
  ticker: string
  interval: string
  candles: CandleDto[]
  indicative: boolean
}

const CANDLE_FIELDS = `
  ticker
  interval
  openTime
  open
  high
  low
  close
  volume
  trades
`

const MARKET_QUOTE_FIELDS = `
  ticker
  lastPriceMinor
  change1mPct
  change15mPct
  change24hPct
  volume15m
  asOf
  fairPriceMinor
  fairChange1mPct
  fairChange15mPct
  fairChange24hPct
  hasTrades
  initialPriceMinor
`

export interface MoverDto {
  ticker: string
  changePct: number
  lastPriceMinor: number
  hypeIndex: number
  velocity: number
  trend: string
}

export interface TopMoversResponse {
  window: string
  items: MoverDto[]
}

export interface MarketQuoteDto {
  ticker: string
  lastPriceMinor: number
  change1mPct?: number
  change15mPct?: number
  change24hPct?: number | null
  volume15m?: number
  asOf?: string
  fairPriceMinor?: number | null
  fairChange1mPct?: number | null
  fairChange15mPct?: number | null
  fairChange24hPct?: number | null
  hasTrades?: boolean | null
  initialPriceMinor?: number | null
}

export { MARKET_QUOTE_FIELDS }

export async function fetchMarketQuotes(signal?: AbortSignal): Promise<MarketQuoteDto[]> {
  const query = `
    query GetMarketQuotes {
      marketQuotes {
        ${MARKET_QUOTE_FIELDS}
      }
    }
  `
  const data = await graphqlRequest<{ marketQuotes: MarketQuoteDto[] }>(query, undefined, { signal })
  if (!Array.isArray(data.marketQuotes)) {
    throw new Error('Invalid quotes response')
  }
  return data.marketQuotes
}

export interface PriceTickDto {
  ticker: string
  priceMinor: number
  change1mPct: number
  change24hPct?: number
  ts: string
  fairPriceMinor?: number
  fairChange1mPct?: number
  fairChange24hPct?: number
  hasTrades?: boolean
}

export interface HypeTickDto {
  ticker: string
  index15m: number
  velocity: number
  trend: string
  ts: string
  fairPriceMinor?: number
  fairChange1mPct?: number
  fairChange24hPct?: number
  hasTrades?: boolean
}

export async function fetchTopMovers(
  window: '1m' | '5m' | '15m' | '1h' | '24h' = '24h',
  by: 'price' | 'hype' | 'velocity' = 'price',
  limit = 100,
  signal?: AbortSignal,
): Promise<TopMoversResponse> {
  const params = new URLSearchParams({ window, by, limit: String(limit) })
  const res = await fetch(`/api/analytics/top-movers?${params.toString()}`, { signal })
  if (!res.ok) {
    throw new Error(`Market data request failed (${res.status})`)
  }
  return (await res.json()) as TopMoversResponse
}

type CandleInterval = '1m' | '5m' | '1h'

const CANDLE_CACHE_TTL_MS = 60_000
const FAIR_SERIES_CACHE_TTL_MS = 10_000
const MAX_CANDLE_CONCURRENCY = 4
const MAX_CANDLE_CACHE_ENTRIES = 200

interface CandleCacheEntry {
  data: MarketSeriesDto
  expiresAt: number
}

const candleCache = new Map<string, CandleCacheEntry>()
const candleInFlight = new Map<string, Promise<MarketSeriesDto>>()
let activeCandleRequests = 0
const pendingCandleSlots: Array<() => void> = []

function abortError(): Error {
  const error = new Error('The operation was aborted.')
  error.name = 'AbortError'
  return error
}

function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) throw abortError()
}

async function waitForAbort<T>(promise: Promise<T>, signal?: AbortSignal): Promise<T> {
  if (!signal) return promise
  throwIfAborted(signal)
  return new Promise<T>((resolve, reject) => {
    const onAbort = () => reject(abortError())
    signal.addEventListener('abort', onAbort, { once: true })
    promise.then(
      (value) => {
        signal.removeEventListener('abort', onAbort)
        resolve(value)
      },
      (error: unknown) => {
        signal.removeEventListener('abort', onAbort)
        reject(error)
      },
    )
  })
}

async function acquireCandleSlot(signal?: AbortSignal): Promise<void> {
  throwIfAborted(signal)
  if (activeCandleRequests < MAX_CANDLE_CONCURRENCY) {
    activeCandleRequests += 1
    return
  }
  await new Promise<void>((resolve, reject) => {
    const grant = () => {
      signal?.removeEventListener('abort', onAbort)
      activeCandleRequests += 1
      resolve()
    }
    const onAbort = () => {
      const index = pendingCandleSlots.indexOf(grant)
      if (index >= 0) pendingCandleSlots.splice(index, 1)
      reject(abortError())
    }
    pendingCandleSlots.push(grant)
    signal?.addEventListener('abort', onAbort, { once: true })
  })
}

function releaseCandleSlot(): void {
  activeCandleRequests = Math.max(0, activeCandleRequests - 1)
  pendingCandleSlots.shift()?.()
}

function candleCacheKey(ticker: string, interval: CandleInterval, limit: number): string {
  return `${ticker.toUpperCase()}:${interval}:${limit}`
}

/** Сбрасывает кэш свечей (используется в тестах и при принудительном обновлении). */
export function clearCandleCache(): void {
  candleCache.clear()
}

export async function fetchMarketSeries(
  ticker: string,
  interval: CandleInterval = '1m',
  limit = 30,
  signal?: AbortSignal,
): Promise<MarketSeriesDto> {
  await acquireCandleSlot(signal)
  try {
    throwIfAborted(signal)
    const query = `
      query GetMarketSeries($ticker: String!, $interval: String!, $limit: Int!) {
        marketSeries(ticker: $ticker, interval: $interval, limit: $limit) {
          ticker
          interval
          indicative
          candles {
            ${CANDLE_FIELDS}
          }
        }
      }
    `
    const data = await graphqlRequest<{ marketSeries: MarketSeriesDto }>(
      query,
      { ticker, interval, limit },
      { signal },
    )
    if (!data.marketSeries) {
      throw new Error('Invalid market series response')
    }
    return {
      ...data.marketSeries,
      candles: Array.isArray(data.marketSeries.candles) ? data.marketSeries.candles : [],
    }
  } finally {
    releaseCandleSlot()
  }
}

export async function fetchMarketSeriesBatch(
  tickers: string[],
  interval: CandleInterval = '1m',
  limit = 30,
  signal?: AbortSignal,
): Promise<MarketSeriesDto[]> {
  const uniqueTickers = [...new Set(tickers.map((ticker) => ticker.trim().toUpperCase()).filter(Boolean))]
  if (uniqueTickers.length === 0) return []
  const query = `
    query GetMarketSeriesBatch($tickers: [String!]!, $interval: String!, $limit: Int!) {
      marketSeriesBatch(tickers: $tickers, interval: $interval, limit: $limit) {
        ticker
        interval
        indicative
        candles {
          ${CANDLE_FIELDS}
        }
      }
    }
  `
  const series: MarketSeriesDto[] = []
  const batchSize = 100
  for (let offset = 0; offset < uniqueTickers.length; offset += batchSize) {
    throwIfAborted(signal)
    const batch = uniqueTickers.slice(offset, offset + batchSize)
    const data = await graphqlRequest<{ marketSeriesBatch: MarketSeriesDto[] }>(
      query,
      { tickers: batch, interval, limit },
      { signal },
    )
    if (!Array.isArray(data.marketSeriesBatch)) {
      throw new Error('Invalid market series batch response')
    }
    for (const item of data.marketSeriesBatch) {
      series.push({
        ...item,
        candles: Array.isArray(item.candles) ? item.candles : [],
      })
    }
  }
  return series
}

export async function fetchCandles(
  ticker: string,
  interval: CandleInterval = '5m',
  limit = 96,
  signal?: AbortSignal,
): Promise<CandleDto[]> {
  const series = await fetchMarketSeries(ticker, interval, limit, signal)
  return series.indicative ? [] : series.candles
}

export async function fetchQuoteSeries(
  ticker: string,
  interval: CandleInterval = '1m',
  limit = 60,
  signal?: AbortSignal,
): Promise<CandleDto[]> {
  const series = await fetchMarketSeries(ticker, interval, limit, signal)
  return series.indicative ? series.candles : []
}

/**
 * Свечи с TTL-кэшем и дедупликацией одновременных запросов.
 * Отмена сигнала отвязывает потребителя от общего запроса, не ломая других ожидающих.
 */
export async function fetchMarketSeriesCached(
  ticker: string,
  interval: CandleInterval = '1m',
  limit = 30,
  signal?: AbortSignal,
  options: { force?: boolean; ttlMs?: number } = {},
): Promise<MarketSeriesDto> {
  throwIfAborted(signal)
  const key = candleCacheKey(ticker, interval, limit)
  const now = Date.now()

  if (!options.force) {
    const cached = candleCache.get(key)
    if (cached && cached.expiresAt > now) {
      return cached.data
    }
  }

  let request = candleInFlight.get(key)
  if (!request) {
    request = fetchMarketSeries(ticker, interval, limit)
      .then((data) => {
        if (candleCache.size >= MAX_CANDLE_CACHE_ENTRIES && !candleCache.has(key)) {
          const oldest = candleCache.keys().next().value
          if (oldest) candleCache.delete(oldest)
        }
        const ttlMs = options.ttlMs ?? (data.indicative ? FAIR_SERIES_CACHE_TTL_MS : CANDLE_CACHE_TTL_MS)
        candleCache.set(key, { data, expiresAt: Date.now() + ttlMs })
        return data
      })
      .finally(() => {
        if (candleInFlight.get(key) === request) candleInFlight.delete(key)
      })
    candleInFlight.set(key, request)
  }

  return waitForAbort(request, signal)
}

export async function fetchCandlesCached(
  ticker: string,
  interval: CandleInterval = '5m',
  limit = 96,
  signal?: AbortSignal,
  options: { force?: boolean; ttlMs?: number } = {},
): Promise<CandleDto[]> {
  const series = await fetchMarketSeriesCached(ticker, interval, limit, signal, options)
  return series.indicative ? [] : series.candles
}

export async function fetchQuoteSeriesCached(
  ticker: string,
  interval: CandleInterval = '1m',
  limit = 60,
  signal?: AbortSignal,
  options: { force?: boolean; ttlMs?: number } = {},
): Promise<CandleDto[]> {
  const series = await fetchMarketSeriesCached(ticker, interval, limit, signal, options)
  return series.indicative ? series.candles : []
}

export function subscribeQuotesStream(
  onPriceTick: (tick: PriceTickDto) => void,
  onHypeTick?: (tick: HypeTickDto) => void,
  onConnectionChange?: (connected: boolean) => void,
): () => void {
  if (typeof EventSource === 'undefined') {
    return () => {}
  }

  const es = new EventSource('/api/quotes/stream')
  es.onopen = () => onConnectionChange?.(true)
  es.onerror = () => onConnectionChange?.(false)
  const handlePrice = (event: MessageEvent<string>) => {
    try {
      const parsed = JSON.parse(event.data) as PriceTickDto
      if (parsed && typeof parsed.ticker === 'string' && typeof parsed.priceMinor === 'number') {
        onPriceTick(parsed)
      }
    } catch {
      // ignore malformed SSE payloads
    }
  }
  const handleHype = (event: MessageEvent<string>) => {
    if (!onHypeTick) return
    try {
      const parsed = JSON.parse(event.data) as HypeTickDto
      if (parsed && typeof parsed.ticker === 'string') {
        onHypeTick(parsed)
      }
    } catch {
      // ignore malformed SSE payloads
    }
  }

  es.addEventListener('price', handlePrice as EventListener)
  es.addEventListener('hype', handleHype as EventListener)
  return () => {
    es.removeEventListener('price', handlePrice as EventListener)
    es.removeEventListener('hype', handleHype as EventListener)
    es.close()
  }
}

export interface LeaderboardEntryDto {
  rank: number
  playerId: string
  displayName: string
  portfolioValueMinor: number
  cashMinor: number
  positionsValueMinor: number
}

export interface LeaderboardDto {
  asOf: string
  entries: LeaderboardEntryDto[]
}

/** Топ трейдеров биржи: портфель, кэш и стоимость позиций в minor units. */
export async function fetchLeaderboard(limit = 5, signal?: AbortSignal): Promise<LeaderboardDto> {
  const query = `
    query GetMarketLeaderboard($limit: Int!) {
      marketLeaderboard(limit: $limit) {
        asOf
        entries {
          rank
          playerId
          displayName
          portfolioValueMinor
          cashMinor
          positionsValueMinor
        }
      }
    }
  `
  const data = await graphqlRequest<{ marketLeaderboard: LeaderboardDto }>(
    query,
    { limit },
    { signal },
  )
  if (!data.marketLeaderboard || !Array.isArray(data.marketLeaderboard.entries)) {
    throw new Error('Invalid leaderboard response')
  }
  return {
    asOf: data.marketLeaderboard.asOf,
    entries: data.marketLeaderboard.entries,
  }
}
