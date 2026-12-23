import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import {
  cancelOrderBff,
  fetchAccountSummary,
  fetchInstruments,
  fetchMemesBatch,
  fetchMyOrders,
  fetchPortfolio,
  fetchTrades,
  placeOrderBff,
  type OrderDto,
  type PortfolioDto,
  type TradeDto,
} from '@/api/exchange'
import {
  fetchMarketQuotes,
  fetchMarketSeriesBatch,
  fetchMarketSeriesCached,
  subscribeQuotesStream,
  type MarketQuoteDto,
  type MarketSeriesDto,
} from '@/api/marketData'
import type { MemeApiItem } from '@/api/memes'
import { MEMES, MEME_ABOUT, MEME_IMAGES, getMeme, type MemeId } from '@/data/memes'
import { normalizeImageUrl } from '@/utils/images'
import { useAuth } from '@/store/AuthContext'
import { formatPrice } from '@/utils/format'
import { withListingBaseline, type ListingSeriesSource } from '@/utils/listingSeries'
import { orderStatusReasonLabel } from '@/utils/orders'
import {
  cancelOrder,
  initialState,
  placeOrder,
  reservedCash,
  reservedUnits,
  validateOrder,
  type ExchangeState,
  type OrderType,
  type Side,
} from './exchangeLogic'

export type MarketStatus = 'loading' | 'live' | 'demo' | 'error'

export interface MarketInstrument {
  id: string
  ticker: string
  memeId: string
  name: string
  price: number
  change24h: number
  series: number[]
  imageUrl?: string
  description?: string
  listedAt?: string
  status: 'TRADING' | 'DELISTED'
  totalShares?: number
  hasTrades?: boolean
  fairPrice?: number
  lastTradedPrice?: number
}

export interface ExchangeOrderItem {
  id: string
  ticker: string
  side: Side
  type: OrderType
  qty: number
  filledQty: number
  price: number
  status: string
  statusReason?: string | null
  createdAt: string
}

export interface ExchangeTradeItem {
  id: string
  date: string
  ticker: string
  side: Side
  qty: number
  price: number
  total: number
}

export interface HoldingItem {
  qty: number
  reservedQty: number
  avgPrice: number
}

export interface OrderSubmitInput {
  ticker: string
  side: Side
  type: OrderType
  qty: number
  limitPrice?: number
}

export interface PlaceResult {
  ok: boolean
  message: string
  order?: ExchangeOrderItem
  accountUpdated?: boolean
}

export type MarketTimeframe = 'realtime' | '1h' | '24h' | '7d'

const TIMEFRAME_CANDLE_PARAMS: Record<MarketTimeframe, { interval: '1m' | '5m' | '1h'; limit: number; mode: '24h' | 'listing'; windowMs: number }> = {
  realtime: { interval: '1m', limit: 30, mode: 'listing', windowMs: 30 * 60_000 },
  '1h': { interval: '1m', limit: 60, mode: 'listing', windowMs: 60 * 60_000 },
  '24h': { interval: '1h', limit: 24, mode: '24h', windowMs: 24 * 60 * 60_000 },
  '7d': { interval: '1h', limit: 168, mode: 'listing', windowMs: 7 * 24 * 60 * 60_000 },
}

interface Ctx {
  status: MarketStatus
  isLive: boolean
  isDemo: boolean
  isStale: boolean
  loading: boolean
  error: string | null
  accountError: string | null
  accountLoading: boolean
  seriesLoading: boolean
  /** Догружает свечи для переданных тикеров и периода; свежие кэшированные пропускает, если не передан force. */
  requestSeries: (
    sources: ListingSeriesSource[],
    timeframe?: MarketTimeframe,
    options?: { force?: boolean },
  ) => Promise<void>
  seriesByTimeframe: Record<MarketTimeframe, Record<string, number[]>>
  instruments: MarketInstrument[]
  getInstrument: (idOrTicker: string) => MarketInstrument | undefined
  cash: number
  reservedCashAmount: number
  holdings: Record<string, HoldingItem>
  orders: ExchangeOrderItem[]
  trades: ExchangeTradeItem[]
  place: (input: OrderSubmitInput) => Promise<PlaceResult>
  cancel: (id: string) => Promise<void>
  refreshAccount: () => Promise<boolean>
  refreshMarket: () => Promise<void>
  retryMarket: () => Promise<void>
}

const ExchangeCtx = createContext<Ctx | null>(null)

const today = () => {
  const d = new Date()
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}`
}

function formatTradeDate(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}`
}

function isDemoMode(): boolean {
  try {
    if (typeof localStorage !== 'undefined' && localStorage.getItem('lolance_demo') === '1') return true
    if (typeof window !== 'undefined' && new URLSearchParams(window.location.search).get('demo') === '1') return true
  } catch {
    // ignore unavailable storage/location
  }
  return false
}

const CATALOG_CACHE_KEY = 'lolance_exchange_catalog_v1'
const CATALOG_CACHE_VERSION = 2
const RETRY_DELAYS_MS = [250, 500]
const REVALIDATE_AFTER_MS = 30_000
const MARKET_LOAD_TIMEOUT_MS = 15_000
const MARKET_TIMEFRAMES: readonly MarketTimeframe[] = ['realtime', '1h', '24h', '7d']
const SERIES_TTL_MS: Record<MarketTimeframe, number> = {
  realtime: 15_000,
  '1h': 15_000,
  '24h': 30_000,
  '7d': 30_000,
}

const round1 = (value: number) => Number(value.toFixed(1))

function resolveQuoteSnapshot(quote: MarketQuoteDto | undefined, fallbackPriceMinor: number) {
  const baseMinor = quote?.lastPriceMinor && quote.lastPriceMinor > 0 ? quote.lastPriceMinor : fallbackPriceMinor
  const fairMinor = quote?.fairPriceMinor && quote.fairPriceMinor > 0 ? quote.fairPriceMinor : undefined
  if (quote?.hasTrades && baseMinor > 0) {
    return {
      price: baseMinor / 100,
      change24h: round1(quote.change24hPct ?? 0),
      hasTrades: true,
      fairPrice: fairMinor ? fairMinor / 100 : undefined,
      lastTradedPrice: baseMinor / 100,
    }
  }
  if (fairMinor !== undefined) {
    return {
      price: fairMinor / 100,
      change24h: round1(quote?.fairChange24hPct ?? quote?.change24hPct ?? 0),
      hasTrades: false,
      fairPrice: fairMinor / 100,
      lastTradedPrice: baseMinor > 0 ? baseMinor / 100 : fairMinor / 100,
    }
  }
  return {
    price: baseMinor / 100,
    change24h: round1(quote?.change24hPct ?? 0),
    hasTrades: Boolean(quote?.hasTrades),
    fairPrice: undefined,
    lastTradedPrice: baseMinor / 100,
  }
}

function appendLivePrice(
  prev: Record<MarketTimeframe, Record<string, number[]>>,
  ticker: string,
  nextPrice: number,
): Record<MarketTimeframe, Record<string, number[]>> {
  let changed = false
  const next = { ...prev }
  for (const tf of MARKET_TIMEFRAMES) {
    const current = prev[tf][ticker]
    if (!current || current.length === 0) {
      next[tf] = { ...prev[tf], [ticker]: [nextPrice, nextPrice] }
      changed = true
    } else if (current.length === 1) {
      next[tf] = { ...prev[tf], [ticker]: [current[0], nextPrice] }
      changed = true
    } else if (current[current.length - 1] !== nextPrice) {
      next[tf] = { ...prev[tf], [ticker]: [current[0], ...current.slice(-22), nextPrice] }
      changed = true
    }
  }
  return changed ? next : prev
}

function settledErrorMessage(result: PromiseSettledResult<unknown>): string | null {
  if (result.status !== 'rejected') return null
  return result.reason instanceof Error ? result.reason.message : 'Не удалось обновить счёт.'
}

interface CatalogSnapshot {
  version: number
  savedAt: number
  instruments: MarketInstrument[]
}

function readCatalogCache(): MarketInstrument[] | null {
  try {
    if (typeof sessionStorage === 'undefined') return null
    const raw = sessionStorage.getItem(CATALOG_CACHE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<CatalogSnapshot>
    if (parsed.version !== CATALOG_CACHE_VERSION || !Array.isArray(parsed.instruments)) return null
    const instruments = parsed.instruments.filter(
      (item): item is MarketInstrument =>
        Boolean(item) &&
        typeof item.id === 'string' &&
        typeof item.ticker === 'string' &&
        typeof item.name === 'string' &&
        typeof item.price === 'number' &&
        Number.isFinite(item.price),
    )
    if (instruments.length === 0) return null
    return instruments.map((item) => ({
      ...item,
      series: Array.isArray(item.series) ? item.series : [],
    }))
  } catch {
    return null
  }
}

function writeCatalogCache(instruments: MarketInstrument[]): void {
  try {
    if (typeof sessionStorage === 'undefined' || instruments.length === 0) return
    const snapshot: CatalogSnapshot = {
      version: CATALOG_CACHE_VERSION,
      savedAt: Date.now(),
      instruments,
    }
    sessionStorage.setItem(CATALOG_CACHE_KEY, JSON.stringify(snapshot))
  } catch {
    // Кэш не критичен: приватный режим/переполнение storage не должны ломать биржу.
  }
}

function wait(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(new Error('Aborted'))
      return
    }
    const onAbort = () => {
      clearTimeout(timer)
      reject(new Error('Aborted'))
    }
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', onAbort)
      resolve()
    }, ms)
    signal.addEventListener('abort', onAbort, { once: true })
  })
}

function toOrderItem(o: OrderDto): ExchangeOrderItem {
  return {
    id: o.orderId,
    ticker: o.ticker.toUpperCase(),
    side: o.side === 'BUY' ? 'buy' : 'sell',
    type: o.type === 'MARKET' ? 'market' : 'limit',
    qty: o.quantity,
    filledQty: o.filledQuantity,
    price: (o.priceMinor ?? o.avgFillPriceMinor ?? 0) / 100,
    status: o.status,
    statusReason: o.statusReason ?? null,
    createdAt: o.createdAt,
  }
}

const DEMO_INSTRUMENTS: MarketInstrument[] = MEMES.map((m) => ({
  id: m.id,
  ticker: m.ticker,
  memeId: m.id,
  name: m.name,
  price: m.price,
  change24h: m.change24h,
  series: m.series,
  imageUrl: normalizeImageUrl(MEME_IMAGES[m.id]?.src),
  description: MEME_ABOUT[m.id],
  status: 'TRADING',
}))

export function ExchangeProvider({ children }: { children: ReactNode }) {
  const { isAuthenticated, user } = useAuth()
  const demoModeRef = useRef(isDemoMode())
  const [initialCache] = useState<MarketInstrument[]>(() =>
    demoModeRef.current ? [] : readCatalogCache() ?? [],
  )
  const [status, setStatus] = useState<MarketStatus>(
    demoModeRef.current ? 'demo' : initialCache.length > 0 ? 'live' : 'loading',
  )
  const [liveInstruments, setLiveInstruments] = useState<MarketInstrument[]>(initialCache)
  const [seriesByTimeframe, setSeriesByTimeframe] = useState<Record<MarketTimeframe, Record<string, number[]>>>({
    realtime: {},
    '1h': {},
    '24h': {},
    '7d': {},
  })
  const [seriesLoading, setSeriesLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [accountError, setAccountError] = useState<string | null>(null)
  const [accountLoading, setAccountLoading] = useState(false)
  const [demoState, setDemoState] = useState<ExchangeState>(initialState)
  const [portfolio, setPortfolio] = useState<PortfolioDto | null>(null)
  const [liveOrders, setLiveOrders] = useState<OrderDto[]>([])
  const [liveTrades, setLiveTrades] = useState<TradeDto[]>([])
  const [createdOrders, setCreatedOrders] = useState<ExchangeOrderItem[]>([])
  const hasLiveDataRef = useRef(initialCache.length > 0)
  const abortRef = useRef<AbortController | null>(null)
  const inFlightRef = useRef<Promise<void> | null>(null)
  const requestIdRef = useRef(0)
  const lastLoadedAtRef = useRef(0)
  const seriesRequestedAtRef = useRef(new Map<string, number>())
  const seriesInFlightRef = useRef(new Set<string>())
  const hasTradesByTickerRef = useRef(new Map<string, boolean>())
  const seriesPendingRef = useRef(0)
  const seriesGenerationRef = useRef(0)
  const streamConnectedRef = useRef(false)
  const accountRequestIdRef = useRef(0)

  const requestSeries = useCallback(
    async (
      sources: ListingSeriesSource[],
      timeframe: MarketTimeframe = '24h',
      options: { force?: boolean } = {},
    ) => {
      const unique = new Map<string, ListingSeriesSource>()
      for (const source of sources) {
        const ticker = source.ticker.toUpperCase()
        if (!ticker || unique.has(ticker)) continue
        unique.set(ticker, { ...source, ticker })
      }
      const now = Date.now()
      const ttlMs = SERIES_TTL_MS[timeframe]
      const items = [...unique.values()].filter((item) => {
        const key = `${timeframe}:${item.ticker}`
        if (seriesInFlightRef.current.has(key)) return false
        if (options.force) return true
        const requestedAt = seriesRequestedAtRef.current.get(key)
        return requestedAt === undefined || now - requestedAt >= ttlMs
      })
      if (items.length === 0) return

      const cfg = TIMEFRAME_CANDLE_PARAMS[timeframe]
      const generation = seriesGenerationRef.current
      for (const item of items) seriesInFlightRef.current.add(`${timeframe}:${item.ticker}`)
      seriesPendingRef.current += 1
      setSeriesLoading(true)

      const results = new Map<string, number[]>()
      const itemByTicker = new Map(items.map((item) => [item.ticker.toUpperCase(), item]))
      try {
        let seriesList: MarketSeriesDto[] = []
        try {
          seriesList = await fetchMarketSeriesBatch(
            items.map((item) => item.ticker),
            cfg.interval,
            cfg.limit,
          )
        } catch {
          // Если batch-запрос недоступен, пробуем получить серии по тикерам.
          const settled = await Promise.allSettled(
            items.map(async (item) => {
              const series = await fetchMarketSeriesCached(item.ticker, cfg.interval, cfg.limit, undefined, {
                force: options.force,
              })
              return { ticker: item.ticker, series }
            }),
          )
          seriesList = settled.flatMap((result) =>
            result.status === 'fulfilled' ? [result.value.series] : [],
          )
        }
        for (const series of seriesList) {
          const item = itemByTicker.get(series.ticker.toUpperCase())
          if (!item) continue
          const ticker = item.ticker
          try {
            const sliced = (series.candles ?? []).slice(-cfg.limit)
            const indicative = Boolean(series.indicative)
            const prepared = indicative && sliced.length >= 2
              ? sliced
              : withListingBaseline(sliced, item, {
                  mode: cfg.mode,
                  windowMs: cfg.windowMs,
                })
            const values = prepared
              .map((candle) => candle.close / 100)
              .filter((value) => Number.isFinite(value))
            if (values.length >= 2) results.set(ticker, values)
            seriesRequestedAtRef.current.set(`${timeframe}:${ticker}`, Date.now())
          } catch {
            // Ошибка одного тикера не валит остальные: строка покажет «нет данных».
          }
        }
        if (results.size > 0 && generation === seriesGenerationRef.current) {
          setSeriesByTimeframe((prev) => {
            const nextBucket = { ...prev[timeframe] }
            for (const [ticker, values] of results) nextBucket[ticker] = values
            return { ...prev, [timeframe]: nextBucket }
          })
        }
      } catch {
        // Полный сбой загрузки серий: тикеры не помечаем загруженными до следующей попытки.
      } finally {
        for (const item of items) seriesInFlightRef.current.delete(`${timeframe}:${item.ticker}`)
        seriesPendingRef.current = Math.max(0, seriesPendingRef.current - 1)
        if (seriesPendingRef.current === 0) setSeriesLoading(false)
      }
    },
    [],
  )

  const loadMarket = useCallback((): Promise<void> => {
    if (demoModeRef.current) {
      setLiveInstruments(DEMO_INSTRUMENTS)
      setSeriesByTimeframe({ realtime: {}, '1h': {}, '24h': {}, '7d': {} })
      setSeriesLoading(false)
      setError(null)
      setStatus('demo')
      return Promise.resolve()
    }
    if (inFlightRef.current) return inFlightRef.current

    const controller = new AbortController()
    abortRef.current = controller
    const { signal } = controller
    const requestId = ++requestIdRef.current
    let timedOut = false
    // Без жёсткой границы один зависший запрос держит inFlightRef навсегда:
    // страница остаётся на скелетоне, а «Повторить» не может запустить новую загрузку.
    const watchdog = setTimeout(() => {
      timedOut = true
      controller.abort()
    }, MARKET_LOAD_TIMEOUT_MS)

    if (!hasLiveDataRef.current) setStatus('loading')

    const task = (async () => {
      let lastError: unknown = null
      for (let attempt = 0; attempt <= RETRY_DELAYS_MS.length; attempt++) {
        if (attempt > 0) {
          try {
            await wait(RETRY_DELAYS_MS[attempt - 1], signal)
          } catch {
            break
          }
        }
        if (signal.aborted) break

        try {
          const insts = await fetchInstruments(signal)
          if (signal.aborted) break
          if (!Array.isArray(insts) || insts.length === 0) {
            throw new Error('На бирже пока нет мемов.')
          }

          const needsMemeFallback = insts.some((inst) => inst.meme === undefined)
          const needsQuoteFallback = insts.some((inst) => inst.marketQuote === undefined)
          const [fallbackMemes, fallbackQuotes] = await Promise.all([
            needsMemeFallback ? fetchMemesBatch(insts.map((i) => i.ticker), signal) : Promise.resolve([]),
            needsQuoteFallback ? fetchMarketQuotes(signal).catch(() => []) : Promise.resolve([]),
          ])
          if (signal.aborted) break

          const memeByTicker = new Map<string, MemeApiItem>()
          const quoteByTicker = new Map<string, MarketQuoteDto>()
          for (const inst of insts) {
            const tickerUpper = inst.ticker.toUpperCase()
            if (inst.meme) memeByTicker.set(tickerUpper, inst.meme)
            if (inst.marketQuote) quoteByTicker.set(tickerUpper, inst.marketQuote)
          }
          for (const meme of fallbackMemes) memeByTicker.set(meme.ticker.toUpperCase(), meme)
          for (const quote of fallbackQuotes) quoteByTicker.set(quote.ticker.toUpperCase(), quote)

          const mapped: MarketInstrument[] = insts.map((inst) => {
            const tickerUpper = inst.ticker.toUpperCase()
            const meme = memeByTicker.get(tickerUpper)
            const quote = quoteByTicker.get(tickerUpper)
            const snapshot = resolveQuoteSnapshot(quote, inst.lastPriceMinor)
            hasTradesByTickerRef.current.set(tickerUpper, snapshot.hasTrades)
            return {
              id: inst.ticker.toLowerCase(),
              ticker: tickerUpper,
              memeId: inst.memeId,
              name: meme?.title ?? inst.ticker,
              price: snapshot.price,
              change24h: snapshot.change24h,
              series: [],
              imageUrl: normalizeImageUrl(meme?.imageUrl),
              description: meme?.description ?? undefined,
              listedAt: inst.listedAt,
              status: inst.status,
              totalShares: inst.totalShares,
              hasTrades: snapshot.hasTrades,
              fairPrice: snapshot.fairPrice,
              lastTradedPrice: snapshot.lastTradedPrice,
            }
          })

          setLiveInstruments((prev) => {
            const prevByTicker = new Map(prev.map((item) => [item.ticker.toUpperCase(), item]))
            const next = mapped.map((item) => {
              if (quoteByTicker.has(item.ticker)) return item
              const previous = prevByTicker.get(item.ticker)
              if (!previous) return item
              // Transient /api/quotes failure or lag must not roll a live fair price back to listing price.
              return {
                ...item,
                price: previous.price,
                change24h: previous.change24h,
                hasTrades: previous.hasTrades ?? item.hasTrades,
                fairPrice: previous.fairPrice,
                lastTradedPrice: previous.lastTradedPrice ?? item.lastTradedPrice,
              }
            })
            writeCatalogCache(next)
            return next
          })
          hasLiveDataRef.current = true
          lastLoadedAtRef.current = Date.now()
          setStatus('live')
          setError(null)
          return
        } catch (err) {
          if (signal.aborted) break
          lastError = err
        }
      }

      // Отмена из-за размонтирования/новой загрузки не должна перерисовывать дерево.
      if (signal.aborted && !timedOut) return

      const message = timedOut
        ? 'Биржа отвечает слишком долго. Проверьте соединение и повторите попытку.'
        : lastError instanceof Error
          ? lastError.message
          : 'Не удалось загрузить биржу.'
      if (hasLiveDataRef.current) {
        setError(message)
        return
      }
      setLiveInstruments([])
      seriesGenerationRef.current += 1
      seriesRequestedAtRef.current.clear()
      seriesInFlightRef.current.clear()
      hasTradesByTickerRef.current.clear()
      setSeriesByTimeframe({ realtime: {}, '1h': {}, '24h': {}, '7d': {} })
      setSeriesLoading(false)
      setStatus('error')
      setError(message)
    })()

    const tracked = task.finally(() => {
      clearTimeout(watchdog)
      if (requestIdRef.current === requestId) {
        inFlightRef.current = null
        abortRef.current = null
      }
    })
    inFlightRef.current = tracked
    return tracked
  }, [])

  const refreshAccount = useCallback(async (): Promise<boolean> => {
    if (status !== 'live' || !isAuthenticated) {
      setPortfolio(null)
      setLiveOrders([])
      setLiveTrades([])
      setCreatedOrders([])
      setAccountError(null)
      setAccountLoading(false)
      return false
    }
    const requestId = ++accountRequestIdRef.current
    const isCurrent = () => requestId === accountRequestIdRef.current
    setAccountLoading(true)
    try {
      try {
        const summary = await fetchAccountSummary({
          ordersStatus: 'ALL',
          ordersSize: 100,
          tradesSize: 50,
        })
        if (!isCurrent()) return false
        if (summary.portfolio) setPortfolio(summary.portfolio)
        setLiveOrders(summary.orders)
        setLiveTrades(summary.trades)
        setCreatedOrders([])
        setAccountError(null)
        return Boolean(summary.portfolio)
      } catch {
        // Старый BFF без accountSummary: откатываемся на отдельные запросы.
      }

      const [portfolioResult, ordersResult, tradesResult] = await Promise.allSettled([
        fetchPortfolio(),
        fetchMyOrders({ status: 'ALL', size: 100 }),
        fetchTrades({ mine: true, size: 50 }),
      ])
      if (!isCurrent()) return false

      if (portfolioResult.status === 'fulfilled') setPortfolio(portfolioResult.value)
      if (ordersResult.status === 'fulfilled') {
        setLiveOrders(ordersResult.value)
        setCreatedOrders([])
      }
      if (tradesResult.status === 'fulfilled') setLiveTrades(tradesResult.value)

      setAccountError(
        [portfolioResult, ordersResult, tradesResult]
          .map(settledErrorMessage)
          .find((message): message is string => Boolean(message)) ?? null,
      )
      return portfolioResult.status === 'fulfilled' && ordersResult.status === 'fulfilled'
    } finally {
      if (isCurrent()) setAccountLoading(false)
    }
  }, [status, isAuthenticated])

  useEffect(() => {
    void loadMarket()
    return () => {
      requestIdRef.current += 1
      abortRef.current?.abort()
      abortRef.current = null
      inFlightRef.current = null
    }
  }, [loadMarket])

  useEffect(() => {
    const revalidate = () => {
      if (demoModeRef.current || document.visibilityState !== 'visible') return
      if (inFlightRef.current) return
      if (status === 'live' && Date.now() - lastLoadedAtRef.current < REVALIDATE_AFTER_MS) return
      if (status === 'live' || status === 'error') void loadMarket()
    }
    window.addEventListener('focus', revalidate)
    document.addEventListener('visibilitychange', revalidate)
    return () => {
      window.removeEventListener('focus', revalidate)
      document.removeEventListener('visibilitychange', revalidate)
    }
  }, [status, loadMarket])

  useEffect(() => {
    if (status === 'live' && isAuthenticated) void refreshAccount()
  }, [status, isAuthenticated, refreshAccount])

  useEffect(() => {
    if (status !== 'live') return
    streamConnectedRef.current = false
    const unsubscribe = subscribeQuotesStream(
      (tick) => {
        const targetTicker = tick.ticker.toUpperCase()
        const nextPrice = tick.priceMinor / 100
        const nextFair = tick.fairPriceMinor && tick.fairPriceMinor > 0 ? tick.fairPriceMinor / 100 : undefined
        hasTradesByTickerRef.current.set(targetTicker, true)
        setLiveInstruments((prev) => {
          let changed = false
          const next = prev.map((inst) => {
            if (inst.ticker !== targetTicker) return inst
            const nextChange = tick.change24hPct === undefined ? inst.change24h : round1(tick.change24hPct)
            const nextFairValue = nextFair ?? inst.fairPrice
            if (
              inst.price === nextPrice &&
              inst.change24h === nextChange &&
              inst.fairPrice === nextFairValue &&
              inst.hasTrades
            ) {
              return inst
            }
            changed = true
            return {
              ...inst,
              price: nextPrice,
              hasTrades: true,
              lastTradedPrice: nextPrice,
              fairPrice: nextFairValue,
              change24h: nextChange,
            }
          })
          return changed ? next : prev
        })
        setSeriesByTimeframe((prev) => appendLivePrice(prev, targetTicker, nextPrice))
      },
      (tick) => {
        if (!tick.fairPriceMinor || tick.fairPriceMinor <= 0) return
        const targetTicker = tick.ticker.toUpperCase()
        const nextFair = tick.fairPriceMinor / 100
        const hasTrades = Boolean(tick.hasTrades || hasTradesByTickerRef.current.get(targetTicker))
        setLiveInstruments((prev) => {
          let changed = false
          const next = prev.map((inst) => {
            if (inst.ticker !== targetTicker) return inst
            const instHasTrades = Boolean(inst.hasTrades || hasTrades)
            const nextPrice = instHasTrades ? inst.price : nextFair
            const nextChange = instHasTrades || tick.fairChange24hPct === undefined
              ? inst.change24h
              : round1(tick.fairChange24hPct)
            if (inst.price === nextPrice && inst.change24h === nextChange && inst.fairPrice === nextFair) {
              return inst
            }
            changed = true
            return { ...inst, price: nextPrice, change24h: nextChange, fairPrice: nextFair }
          })
          return changed ? next : prev
        })
        if (!hasTrades) {
          setSeriesByTimeframe((prev) => appendLivePrice(prev, targetTicker, nextFair))
        }
      },
      (connected) => {
        streamConnectedRef.current = connected
      },
    )
    return () => {
      streamConnectedRef.current = false
      unsubscribe()
    }
  }, [status])

  // Фоновое real-time обновление котировок и каталога на главной странице биржи,
  // чтобы данные оставались актуальными даже при простоях/обрывах SSE.
  useEffect(() => {
    if (status !== 'live' || demoModeRef.current) return
    const QUOTES_POLL_MS = 3_000
    let active = true
    let pollInFlight = false

    const pollQuotes = async () => {
      // При живом SSE опрос не нужен — не дублируем поток запросами каждые 3 секунды.
      if (!active || streamConnectedRef.current || pollInFlight || document.visibilityState !== 'visible') return
      pollInFlight = true
      try {
        const quotes = await fetchMarketQuotes()
        if (!active || !Array.isArray(quotes) || quotes.length === 0) return
        const quoteByTicker = new Map(quotes.map((q) => [q.ticker.toUpperCase(), q]))
        const resolvedByTicker = new Map<string, number>()
        setLiveInstruments((prev) => {
          let changed = false
          const next = prev.map((inst) => {
            const tickerUpper = inst.ticker.toUpperCase()
            const q = quoteByTicker.get(tickerUpper)
            if (!q) return inst
            const fallbackMinor = Math.round((inst.lastTradedPrice ?? inst.price) * 100)
            const snapshot = resolveQuoteSnapshot(q, fallbackMinor)
            if (!(snapshot.price > 0)) return inst
            hasTradesByTickerRef.current.set(tickerUpper, snapshot.hasTrades)
            resolvedByTicker.set(tickerUpper, snapshot.price)
            if (
              inst.price === snapshot.price &&
              inst.change24h === snapshot.change24h &&
              Boolean(inst.hasTrades) === snapshot.hasTrades &&
              inst.fairPrice === snapshot.fairPrice
            ) {
              return inst
            }
            changed = true
            return {
              ...inst,
              price: snapshot.price,
              change24h: snapshot.change24h,
              hasTrades: snapshot.hasTrades,
              fairPrice: snapshot.fairPrice,
              lastTradedPrice: snapshot.lastTradedPrice,
            }
          })
          if (changed) writeCatalogCache(next)
          return changed ? next : prev
        })
        if (resolvedByTicker.size === 0) {
          for (const [ticker, q] of quoteByTicker) {
            const snapshot = resolveQuoteSnapshot(q, q.lastPriceMinor)
            if (snapshot.price > 0) resolvedByTicker.set(ticker, snapshot.price)
          }
        }
        setSeriesByTimeframe((prev) => {
          let next = prev
          for (const [ticker, nextPrice] of resolvedByTicker) {
            next = appendLivePrice(next, ticker, nextPrice)
          }
          return next
        })
      } catch {
        // тихий фоновый поллинг не переводит биржу в ошибку
      } finally {
        pollInFlight = false
      }
    }

    const quotesTimer = window.setInterval(() => void pollQuotes(), QUOTES_POLL_MS)
    // Каталог перепроверяется по focus/visibilitychange (revalidate выше) и SSE;
    // отдельный 30-секундный таймер зря дёргал GraphQL в фоне.

    return () => {
      active = false
      window.clearInterval(quotesTimer)
      streamConnectedRef.current = false
    }
  }, [status])

  const instruments = useMemo(() => {
    if (status === 'demo') return DEMO_INSTRUMENTS
    if (status !== 'live') return []
    return liveInstruments.map((inst) => ({
      ...inst,
      series: seriesByTimeframe['24h'][inst.ticker.toUpperCase()] ?? [],
    }))
  }, [status, liveInstruments, seriesByTimeframe])

  const getInstrument = useCallback(
    (idOrTicker: string) => {
      const needle = idOrTicker.trim().toLowerCase()
      if (!needle) return undefined
      return instruments.find(
        (m) => m.id.toLowerCase() === needle || m.ticker.toLowerCase() === needle,
      )
    },
    [instruments],
  )

  const cash = useMemo(() => {
    if (status === 'live') {
      return portfolio ? portfolio.balanceMinor / 100 : 0
    }
    return demoState.cash
  }, [status, portfolio, demoState.cash])

  const reservedCashAmount = useMemo(() => {
    if (status === 'live') {
      return portfolio ? portfolio.reservedMinor / 100 : 0
    }
    return reservedCash(demoState)
  }, [status, portfolio, demoState])

  const holdings = useMemo(() => {
    const map: Record<string, HoldingItem> = {}
    if (status === 'live') {
      for (const pos of portfolio?.positions ?? []) {
        map[pos.ticker.toUpperCase()] = {
          qty: pos.quantity,
          reservedQty: pos.reservedQuantity,
          avgPrice: pos.avgPriceMinor / 100,
        }
      }
    } else if (status === 'demo') {
      for (const m of MEMES) {
        const qty = demoState.holdings[m.id] ?? 0
        const resQty = reservedUnits(demoState, m.id)
        if (qty > 0 || resQty > 0) {
          map[m.ticker.toUpperCase()] = {
            qty,
            reservedQty: resQty,
            avgPrice: m.price,
          }
        }
      }
    }
    return map
  }, [status, portfolio, demoState])

  const orders = useMemo<ExchangeOrderItem[]>(() => {
    if (status === 'live') {
      const merged = [...createdOrders, ...liveOrders.map(toOrderItem)]
      const seen = new Set<string>()
      return merged.filter((order) => {
        if (seen.has(order.id)) return false
        seen.add(order.id)
        return true
      })
    }
    if (status === 'demo') {
      return demoState.orders.map((o) => ({
        id: o.id,
        ticker: getMeme(o.ticker)?.ticker ?? o.ticker.toUpperCase(),
        side: o.side,
        type: 'limit',
        qty: o.qty,
        filledQty: 0,
        price: o.price,
        status: 'OPEN',
        createdAt: '',
      }))
    }
    return []
  }, [status, liveOrders, createdOrders, demoState.orders])

  const trades = useMemo<ExchangeTradeItem[]>(() => {
    if (status === 'live') {
      return liveTrades.map((t) => {
        const side: Side = user?.playerId && t.sellerId === user.playerId ? 'sell' : 'buy'
        const price = t.priceMinor / 100
        return {
          id: t.tradeId,
          date: formatTradeDate(t.executedAt),
          ticker: t.ticker.toUpperCase(),
          side,
          qty: t.quantity,
          price,
          total: price * t.quantity,
        }
      })
    }
    if (status === 'demo') {
      return demoState.trades.map((t) => ({
        id: t.id,
        date: t.date,
        ticker: getMeme(t.ticker)?.ticker ?? t.ticker.toUpperCase(),
        side: t.side,
        qty: t.qty,
        price: t.qty > 0 ? t.total / t.qty : 0,
        total: t.total,
      }))
    }
    return []
  }, [status, liveTrades, user?.playerId, demoState.trades])

  const place = useCallback(
    async (input: OrderSubmitInput): Promise<PlaceResult> => {
      if (status === 'demo') {
        const inst = getInstrument(input.ticker)
        if (!inst) return { ok: false, message: 'Инструмент не найден.' }
        const demoId = inst.id as MemeId
        const demoInput = { ...input, ticker: demoId }
        const error = validateOrder(demoState, demoInput)
        if (error) return { ok: false, message: error }
        const { state: next, executed } = placeOrder(demoState, demoInput, today())
        setDemoState(next)
        const sum = formatPrice(next.trades[0]?.total ?? 0)
        const verb = input.side === 'buy' ? 'куплено' : 'продано'
        return {
          ok: true,
          message: executed
            ? `Демо-сделка исполнена: ${verb} ${input.qty} ${inst.ticker} на ${sum}. Деньги виртуальные.`
            : `Демо-заявка размещена: ${input.side === 'buy' ? 'покупка' : 'продажа'} ${input.qty} ${inst.ticker} по ${formatPrice(input.limitPrice ?? 0)}. Она ждёт в разделе «Заявки».`,
        }
      }

      if (status !== 'live') {
        return {
          ok: false,
          message:
            status === 'loading'
              ? 'Биржа загружается. Повторите попытку через мгновение.'
              : 'Биржа временно недоступна. Проверьте соединение и повторите.',
        }
      }

      if (!isAuthenticated) {
        return { ok: false, message: 'Чтобы торговать на бирже, войдите в аккаунт.' }
      }
      const inst = getInstrument(input.ticker)
      if (!inst) return { ok: false, message: 'Инструмент не найден.' }
      if (!Number.isInteger(input.qty) || input.qty <= 0) {
        return { ok: false, message: 'Укажите целое количество больше нуля.' }
      }
      if (input.type === 'limit' && (!input.limitPrice || input.limitPrice <= 0)) {
        return { ok: false, message: 'Укажите лимитную цену больше нуля.' }
      }
      try {
        const created = await placeOrderBff({
          ticker: inst.ticker,
          side: input.side === 'buy' ? 'BUY' : 'SELL',
          type: input.type === 'market' ? 'MARKET' : 'LIMIT',
          quantity: input.qty,
          priceMinor: input.type === 'limit' ? Math.round((input.limitPrice ?? 0) * 100) : null,
        })
        const order = toOrderItem(created)
        setCreatedOrders((prev) => [order, ...prev])
        const accountUpdated = await refreshAccount()
        const verb = input.side === 'buy' ? 'покупка' : 'продажа'
        const reason = orderStatusReasonLabel(created.statusReason ?? order.statusReason)
        const operation = `${verb} ${created.quantity} ${created.ticker}`

        if (created.status === 'REJECTED') {
          return {
            ok: false,
            order,
            accountUpdated,
            message: `Заявка отклонена: ${operation}.${reason ? ` ${reason}` : ' Причина не указана.'}`,
          }
        }
        if (created.status === 'CANCELLED') {
          return {
            ok: false,
            order,
            accountUpdated,
            message: `Заявка отменена: ${operation}.${reason ? ` ${reason}` : ''}`,
          }
        }
        const statusLabel =
          created.status === 'FILLED'
            ? 'исполнена'
            : created.status === 'PARTIALLY_FILLED'
              ? 'частично исполнена'
              : 'размещена'
        return {
          ok: true,
          order,
          accountUpdated,
          message: `Заявка ${statusLabel}: ${operation}.`,
        }
      } catch (err: unknown) {
        return {
          ok: false,
          message: err instanceof Error ? err.message : 'Не удалось разместить заявку.',
        }
      }
    },
    [status, isAuthenticated, getInstrument, refreshAccount, demoState],
  )

  const cancel = useCallback(
    async (id: string) => {
      if (status === 'demo') {
        setDemoState((s) => cancelOrder(s, id))
        return
      }
      if (status !== 'live') return
      if (!isAuthenticated) return
      await cancelOrderBff(id)
      const accountUpdated = await refreshAccount()
      if (!accountUpdated) {
        setCreatedOrders((prev) => prev.map((o) => (o.id === id ? { ...o, status: 'CANCELLED', statusReason: 'USER_CANCEL' } : o)))
        setLiveOrders((prev) => prev.map((o) => (o.orderId === id ? { ...o, status: 'CANCELLED', statusReason: 'USER_CANCEL' } : o)))
      }
    },
    [status, isAuthenticated, refreshAccount],
  )

  const value = useMemo<Ctx>(
    () => ({
      status,
      isLive: status === 'live',
      isDemo: status === 'demo',
      isStale: status === 'live' && error !== null,
      loading: status === 'loading',
      error,
      accountError,
      accountLoading,
      seriesLoading,
      requestSeries,
      seriesByTimeframe,
      instruments,
      getInstrument,
      cash,
      reservedCashAmount,
      holdings,
      orders,
      trades,
      place,
      cancel,
      refreshAccount,
      refreshMarket: loadMarket,
      retryMarket: loadMarket,
    }),
    [
      status,
      error,
      accountError,
      accountLoading,
      seriesLoading,
      requestSeries,
      seriesByTimeframe,
      instruments,
      getInstrument,
      cash,
      reservedCashAmount,
      holdings,
      orders,
      trades,
      place,
      cancel,
      refreshAccount,
      loadMarket,
    ],
  )

  return <ExchangeCtx.Provider value={value}>{children}</ExchangeCtx.Provider>
}

export function useExchange(): Ctx {
  const c = useContext(ExchangeCtx)
  if (!c) throw new Error('useExchange must be used inside ExchangeProvider')
  return c
}
