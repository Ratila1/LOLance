import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  cancelOrderBff,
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
import { fetchMarketQuotes, subscribeQuotesStream } from '@/api/marketData'
import { MEMES, MEME_ABOUT, MEME_IMAGES, getMeme, type MemeId } from '@/data/memes'
import { useAuth } from '@/store/AuthContext'
import { formatPrice } from '@/utils/format'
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
  status: 'TRADING' | 'DELISTED'
  totalShares?: number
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
}

interface Ctx {
  isLive: boolean
  loading: boolean
  instruments: MarketInstrument[]
  getInstrument: (idOrTicker: string) => MarketInstrument | undefined
  cash: number
  reservedCashAmount: number
  holdings: Record<string, HoldingItem>
  orders: ExchangeOrderItem[]
  trades: ExchangeTradeItem[]
  place: (input: OrderSubmitInput) => Promise<PlaceResult>
  cancel: (id: string) => Promise<void>
  refreshAccount: () => Promise<void>
  refreshMarket: () => Promise<void>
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

const DEMO_INSTRUMENTS: MarketInstrument[] = MEMES.map((m) => ({
  id: m.id,
  ticker: m.ticker,
  memeId: m.id,
  name: m.name,
  price: m.price,
  change24h: m.change24h,
  series: m.series,
  imageUrl: MEME_IMAGES[m.id]?.src,
  description: MEME_ABOUT[m.id],
  status: 'TRADING',
}))

export function ExchangeProvider({ children }: { children: ReactNode }) {
  const { isAuthenticated, user } = useAuth()
  const [demoState, setDemoState] = useState<ExchangeState>(initialState)
  const [isLive, setIsLive] = useState(false)
  const [loading, setLoading] = useState(true)
  const [liveInstruments, setLiveInstruments] = useState<MarketInstrument[]>([])
  const [portfolio, setPortfolio] = useState<PortfolioDto | null>(null)
  const [liveOrders, setLiveOrders] = useState<OrderDto[]>([])
  const [liveTrades, setLiveTrades] = useState<TradeDto[]>([])

  const loadMarket = useCallback(async (signal?: AbortSignal) => {
    try {
      const [insts, quotes] = await Promise.all([
        fetchInstruments(signal),
        fetchMarketQuotes(signal).catch(() => []),
      ])
      const tickers = insts.map((i) => i.ticker)
      const memes = await fetchMemesBatch(tickers, signal).catch(() => [])
      const memeByTicker = new Map(memes.map((m) => [m.ticker.toUpperCase(), m]))
      const quoteByTicker = new Map(quotes.map((quote) => [quote.ticker.toUpperCase(), quote]))

      const mapped: MarketInstrument[] = insts.map((inst) => {
        const tickerUpper = inst.ticker.toUpperCase()
        const meme = memeByTicker.get(tickerUpper)
        const quote = quoteByTicker.get(tickerUpper)
        const rawPriceMinor =
          quote?.lastPriceMinor && quote.lastPriceMinor > 0 ? quote.lastPriceMinor : inst.lastPriceMinor
        const price = rawPriceMinor / 100
        const change24h = Number((quote?.change24hPct ?? 0).toFixed(1))
        return {
          id: inst.ticker.toLowerCase(),
          ticker: tickerUpper,
          memeId: inst.memeId,
          name: meme?.title ?? inst.ticker,
          price,
          change24h,
          series: [
            Math.max(1, price * 0.92),
            Math.max(1, price * 0.95),
            Math.max(1, price * 0.93),
            Math.max(1, price * 0.98),
            Math.max(1, price),
          ],
          imageUrl: meme?.imageUrl,
          description: meme?.description ?? undefined,
          status: inst.status,
          totalShares: inst.totalShares,
        }
      })

      if (!signal?.aborted) {
        setLiveInstruments(mapped)
        setIsLive(true)
      }
    } catch {
      if (!signal?.aborted) {
        setIsLive(false)
      }
    } finally {
      if (!signal?.aborted) {
        setLoading(false)
      }
    }
  }, [])

  const refreshAccount = useCallback(async () => {
    if (!isLive || !isAuthenticated) {
      setPortfolio(null)
      setLiveOrders([])
      setLiveTrades([])
      return
    }
    try {
      const [portRes, ordersRes, tradesRes] = await Promise.all([
        fetchPortfolio(),
        fetchMyOrders({ status: 'OPEN', size: 100 }),
        fetchTrades({ mine: true, size: 50 }),
      ])
      setPortfolio(portRes)
      setLiveOrders(ordersRes)
      setLiveTrades(tradesRes)
    } catch {
      // keep previous account state on transient error
    }
  }, [isLive, isAuthenticated])

  useEffect(() => {
    const controller = new AbortController()
    loadMarket(controller.signal)
    return () => controller.abort()
  }, [loadMarket])

  useEffect(() => {
    refreshAccount()
  }, [refreshAccount])

  useEffect(() => {
    if (!isLive) return
    return subscribeQuotesStream((tick) => {
      const targetTicker = tick.ticker.toUpperCase()
      const nextPrice = tick.priceMinor / 100
      setLiveInstruments((prev) =>
        prev.map((inst) => {
          if (inst.ticker !== targetTicker) return inst
          return {
            ...inst,
            price: nextPrice,
            change24h: tick.change24hPct === undefined ? inst.change24h : Number(tick.change24hPct.toFixed(1)),
            series: [...inst.series.slice(-23), nextPrice],
          }
        }),
      )
    })
  }, [isLive])

  const instruments = isLive ? liveInstruments : DEMO_INSTRUMENTS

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
    if (isLive) {
      return portfolio ? portfolio.balanceMinor / 100 : 0
    }
    return demoState.cash
  }, [isLive, portfolio, demoState.cash])

  const reservedCashAmount = useMemo(() => {
    if (isLive) {
      return portfolio ? portfolio.reservedMinor / 100 : 0
    }
    return reservedCash(demoState)
  }, [isLive, portfolio, demoState])

  const holdings = useMemo(() => {
    const map: Record<string, HoldingItem> = {}
    if (isLive) {
      for (const pos of portfolio?.positions ?? []) {
        map[pos.ticker.toUpperCase()] = {
          qty: pos.quantity,
          reservedQty: pos.reservedQuantity,
          avgPrice: pos.avgPriceMinor / 100,
        }
      }
    } else {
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
  }, [isLive, portfolio, demoState])

  const orders = useMemo<ExchangeOrderItem[]>(() => {
    if (isLive) {
      return liveOrders.map((o) => ({
        id: o.orderId,
        ticker: o.ticker.toUpperCase(),
        side: o.side === 'BUY' ? 'buy' : 'sell',
        type: o.type === 'MARKET' ? 'market' : 'limit',
        qty: o.quantity,
        filledQty: o.filledQuantity,
        price: (o.priceMinor ?? o.avgFillPriceMinor ?? 0) / 100,
        status: o.status,
        createdAt: o.createdAt,
      }))
    }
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
  }, [isLive, liveOrders, demoState.orders])

  const trades = useMemo<ExchangeTradeItem[]>(() => {
    if (isLive) {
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
    return demoState.trades.map((t) => ({
      id: t.id,
      date: t.date,
      ticker: getMeme(t.ticker)?.ticker ?? t.ticker.toUpperCase(),
      side: t.side,
      qty: t.qty,
      price: t.qty > 0 ? t.total / t.qty : 0,
      total: t.total,
    }))
  }, [isLive, liveTrades, user?.playerId, demoState.trades])

  const place = useCallback(
    async (input: OrderSubmitInput): Promise<PlaceResult> => {
      const inst = getInstrument(input.ticker)
      if (!inst) {
        return { ok: false, message: 'Инструмент не найден.' }
      }

      if (isLive) {
        if (!isAuthenticated) {
          return { ok: false, message: 'Чтобы торговать на бирже, войдите в аккаунт.' }
        }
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
          await Promise.all([refreshAccount(), loadMarket()])
          const verb = input.side === 'buy' ? 'покупка' : 'продажа'
          return {
            ok: true,
            message:
              created.status === 'FILLED'
                ? `Заявка исполнена: ${verb} ${created.quantity} ${created.ticker}.`
                : `Заявка размещена: ${verb} ${created.quantity} ${created.ticker}.`,
          }
        } catch (err: unknown) {
          return {
            ok: false,
            message: err instanceof Error ? err.message : 'Не удалось разместить заявку.',
          }
        }
      }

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
    },
    [getInstrument, isLive, isAuthenticated, refreshAccount, loadMarket, demoState],
  )

  const cancel = useCallback(
    async (id: string) => {
      if (isLive) {
        if (!isAuthenticated) return
        await cancelOrderBff(id)
        await refreshAccount()
        return
      }
      setDemoState((s) => cancelOrder(s, id))
    },
    [isLive, isAuthenticated, refreshAccount],
  )

  const value = useMemo<Ctx>(
    () => ({
      isLive,
      loading,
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
    }),
    [
      isLive,
      loading,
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
