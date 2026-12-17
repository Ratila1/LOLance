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

export async function fetchCandles(
  ticker: string,
  interval: '1m' | '5m' | '1h' = '5m',
  limit = 96,
  signal?: AbortSignal,
): Promise<CandleDto[]> {
  const params = new URLSearchParams({ interval, limit: String(limit) })
  const res = await fetch(`/api/candles/${encodeURIComponent(ticker)}?${params.toString()}`, { signal })
  if (!res.ok) {
    throw new Error(`Candles request failed (${res.status})`)
  }
  return (await res.json()) as CandleDto[]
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
