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
  change24hPct: number
}

export async function fetchMarketQuotes(signal?: AbortSignal): Promise<MarketQuoteDto[]> {
  const res = await fetch('/api/quotes', { signal })
  if (!res.ok) {
    throw new Error(`Quotes request failed (${res.status})`)
  }
  const quotes: unknown = await res.json()
  if (!Array.isArray(quotes)) {
    throw new Error('Invalid quotes response')
  }
  return quotes as MarketQuoteDto[]
}

export interface PriceTickDto {
  ticker: string
  priceMinor: number
  change1mPct: number
  change24hPct?: number
  ts: string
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
const MAX_CANDLE_CONCURRENCY = 4
const MAX_CANDLE_CACHE_ENTRIES = 200

interface CandleCacheEntry {
  data: CandleDto[]
  expiresAt: number
}

const candleCache = new Map<string, CandleCacheEntry>()
const candleInFlight = new Map<string, Promise<CandleDto[]>>()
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

export async function fetchCandles(
  ticker: string,
  interval: CandleInterval = '5m',
  limit = 96,
  signal?: AbortSignal,
): Promise<CandleDto[]> {
  await acquireCandleSlot(signal)
  try {
    throwIfAborted(signal)
    const params = new URLSearchParams({ interval, limit: String(limit) })
    const res = await fetch(`/api/candles/${encodeURIComponent(ticker)}?${params.toString()}`, { signal })
    if (!res.ok) {
      throw new Error(`Candles request failed (${res.status})`)
    }
    return (await res.json()) as CandleDto[]
  } finally {
    releaseCandleSlot()
  }
}

/**
 * Свечи с TTL-кэшем и дедупликацией одновременных запросов.
 * Отмена сигнала отвязывает потребителя от общего запроса, не ломая других ожидающих.
 */
export async function fetchCandlesCached(
  ticker: string,
  interval: CandleInterval = '5m',
  limit = 96,
  signal?: AbortSignal,
  options: { force?: boolean; ttlMs?: number } = {},
): Promise<CandleDto[]> {
  throwIfAborted(signal)
  const key = candleCacheKey(ticker, interval, limit)
  const now = Date.now()
  const ttlMs = options.ttlMs ?? CANDLE_CACHE_TTL_MS

  if (!options.force) {
    const cached = candleCache.get(key)
    if (cached && cached.expiresAt > now) {
      return cached.data
    }
  }

  let request = candleInFlight.get(key)
  if (!request) {
    request = fetchCandles(ticker, interval, limit)
      .then((data) => {
        if (candleCache.size >= MAX_CANDLE_CACHE_ENTRIES && !candleCache.has(key)) {
          const oldest = candleCache.keys().next().value
          if (oldest) candleCache.delete(oldest)
        }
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

export function subscribeQuotesStream(onPriceTick: (tick: PriceTickDto) => void): () => void {
  if (typeof EventSource === 'undefined') {
    return () => {}
  }

  const es = new EventSource('/api/quotes/stream')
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

  es.addEventListener('price', handlePrice as EventListener)
  return () => {
    es.removeEventListener('price', handlePrice as EventListener)
    es.close()
  }
}
