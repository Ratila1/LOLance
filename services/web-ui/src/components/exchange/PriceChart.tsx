import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent as ReactKeyboardEvent,
  type MouseEvent,
  type PointerEvent as ReactPointerEvent,
  type WheelEvent as ReactWheelEvent,
} from 'react'
import { fetchMarketSeriesCached, type CandleDto } from '@/api/marketData'
import { useExchange, type MarketInstrument } from '@/store/ExchangeContext'
import { useSlidingIndicator } from '@/components/ui/useSlidingIndicator'
import type { Meme } from '@/data/memes'
import { axisTicks, makeSeries } from '@/data/series'
import { changeDirection, formatChange, formatInt, formatPrice } from '@/utils/format'
import { withListingBaseline } from '@/utils/listingSeries'

export type ChartRange = 'live' | '1m' | '15m' | '1h'

const CHART_RANGES: { id: ChartRange; label: string }[] = [
  { id: 'live', label: 'Live' },
  { id: '1m', label: '1м' },
  { id: '15m', label: '15м' },
  { id: '1h', label: '1ч' },
]

const RANGE_TO_CANDLE: Record<
  ChartRange,
  { interval: '1m' | '5m' | '1h'; limit: number; windowMs: number; refreshMs: number }
> = {
  live: { interval: '1m', limit: 30, windowMs: 15 * 60_000, refreshMs: 2_500 },
  '1m': { interval: '1m', limit: 20, windowMs: 20 * 60_000, refreshMs: 5_000 },
  '15m': { interval: '1m', limit: 90, windowMs: 90 * 60_000, refreshMs: 8_000 },
  '1h': { interval: '5m', limit: 72, windowMs: 6 * 60 * 60_000, refreshMs: 15_000 },
}

const DEMO_X_LABELS: Record<ChartRange, string[]> = {
  live: ['сейчас -40с', '-30с', '-20с', '-10с', 'сейчас'],
  '1m': ['16:00', '16:05', '16:10', '16:15', '16:20'],
  '15m': ['15:00', '15:20', '15:40', '16:00', '16:20'],
  '1h': ['10:00', '11:30', '13:00', '14:30', '16:00'],
}

const MAX_RENDERED_CANDLES = 72
const TARGET_FILLED_BUCKETS = 36
const LIVE_BAR_INTERVAL_MS = 5_000
const MIN_ZOOM_CANDLES = 6
const MIN_PRICE_SCALE = 0.15
const MAX_PRICE_SCALE = 6

function formatCandleAxisTime(iso: string, range: ChartRange): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  if (range === 'live') {
    return d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
  }
  return d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })
}

function formatTooltipTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')} ${d.toLocaleTimeString('ru-RU', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })}`
}

function formatAxisPrice(value: number, step: number): string {
  if (!Number.isFinite(value)) return '—'
  const absStep = Math.abs(step)
  const decimals = absStep < 0.02 ? 3 : absStep < 0.5 ? 2 : absStep < 5 ? 1 : 0
  return `${value.toFixed(decimals).replace('.', ',')}`
}

function computeCandleAxis(values: number[], count = 5, priceScale = 1) {
  const finite = values.filter(Number.isFinite)
  if (finite.length === 0) {
    return { top: 1, bottom: 0, step: 0.25, ticks: [1, 0.75, 0.5, 0.25, 0] }
  }
  const rawMin = Math.min(...finite)
  const rawMax = Math.max(...finite)
  const mid = (rawMin + rawMax) / 2
  const baseHalf = rawMax > rawMin ? (rawMax - rawMin) / 2 : Math.max(Math.abs(mid) * 0.015, 0.08)
  const scaledHalf = baseHalf * 1.15 * priceScale
  let bottom = mid - scaledHalf
  let top = mid + scaledHalf
  if (bottom < 0) {
    top = Math.max(top, scaledHalf * 2)
    bottom = 0
  }
  const step = (top - bottom) / (count - 1)
  const ticks = Array.from({ length: count }, (_, i) => top - step * i)
  return { top, bottom, step, ticks }
}

/**
 * Приводит свечи к непрерывному биржевому виду:
 * - если между одиночной сделкой и предыдущей свечой цена сдвинулась, привязываем open к prevClose,
 *   чтобы движение цены сразу отображалось полноценным зелёным/красным телом свечи;
 * - заполняем пропуски между барами плоскими тиками и вплетаем живые ценовые тики.
 */
function buildContinuousCandles(
  candles: CandleDto[],
  liveExtra: CandleDto[],
  currentPrice: number,
  windowMs: number,
): CandleDto[] {
  const combined = [...candles, ...liveExtra].sort(
    (a, b) => Date.parse(a.openTime) - Date.parse(b.openTime),
  )
  if (combined.length === 0) return []

  const deduped: CandleDto[] = []
  for (const c of combined) {
    const prev = deduped[deduped.length - 1]
    if (prev && prev.openTime === c.openTime) {
      deduped[deduped.length - 1] = {
        ...prev,
        high: Math.max(prev.high, c.high),
        low: Math.min(prev.low, c.low),
        close: c.close,
        volume: Math.max(prev.volume, c.volume),
        trades: Math.max(prev.trades, c.trades),
      }
    } else {
      deduped.push({ ...c })
    }
  }

  let working = deduped
  if (deduped.length < TARGET_FILLED_BUCKETS && deduped.length >= 2) {
    const rawFirstMs = Date.parse(deduped[0].openTime)
    const lastMs = Date.parse(deduped[deduped.length - 1].openTime)
    if (Number.isFinite(rawFirstMs) && Number.isFinite(lastMs) && lastMs > rawFirstMs) {
      const firstMs = Math.max(rawFirstMs, lastMs - windowMs)
      const totalSpan = Math.max(15_000, lastMs - firstMs)
      const stepMs = Math.max(5_000, Math.ceil(totalSpan / (TARGET_FILLED_BUCKETS - 1)))
      const bucketMap = new Map<number, CandleDto>()

      for (const candle of deduped) {
        const ts = Date.parse(candle.openTime)
        if (!Number.isFinite(ts)) continue
        const clampedTs = Math.max(firstMs, Math.min(lastMs, ts))
        const idx = Math.min(
          TARGET_FILLED_BUCKETS - 1,
          Math.max(0, Math.round((clampedTs - firstMs) / stepMs)),
        )
        const existing = bucketMap.get(idx)
        if (!existing) {
          bucketMap.set(idx, { ...candle })
        } else {
          bucketMap.set(idx, {
            ...existing,
            high: Math.max(existing.high, candle.high),
            low: Math.min(existing.low, candle.low),
            close: candle.close,
            volume: existing.volume + candle.volume,
            trades: existing.trades + candle.trades,
          })
        }
      }

      const filled: CandleDto[] = []
      let prevClose = deduped[0].open > 0 ? deduped[0].open : deduped[0].close
      for (let i = 0; i < TARGET_FILLED_BUCKETS; i++) {
        const hit = bucketMap.get(i)
        if (hit) {
          const open = hit.open === hit.close && prevClose > 0 && prevClose !== hit.close
            ? prevClose
            : hit.open
          const normalized: CandleDto = {
            ...hit,
            open,
            high: Math.max(hit.high, open, hit.close),
            low: Math.min(hit.low, open, hit.close),
          }
          filled.push(normalized)
          prevClose = normalized.close > 0 ? normalized.close : prevClose
        } else {
          const bucketTime = new Date(firstMs + i * stepMs).toISOString()
          filled.push({
            ticker: deduped[0].ticker,
            interval: deduped[0].interval,
            openTime: bucketTime,
            open: prevClose,
            high: prevClose,
            low: prevClose,
            close: prevClose,
            volume: 0,
            trades: 0,
          })
        }
      }
      working = filled
    }
  }

  const sliced = working.slice(-MAX_RENDERED_CANDLES)
  if (sliced.length === 0 || !Number.isFinite(currentPrice) || currentPrice <= 0) return sliced
  const currentMinor = Math.round(currentPrice * 100)
  const last = sliced[sliced.length - 1]
  const prevBeforeLast = sliced.length >= 2 ? sliced[sliced.length - 2] : null
  const open = last.open === currentMinor && prevBeforeLast && prevBeforeLast.close > 0
    ? prevBeforeLast.close
    : last.open
  return [
    ...sliced.slice(0, -1),
    {
      ...last,
      open,
      close: currentMinor,
      high: Math.max(last.high, open, currentMinor),
      low: Math.min(last.low, open, currentMinor),
    },
  ]
}

function computeSmaSeries(candles: CandleDto[], period: number): (number | null)[] {
  const result: (number | null)[] = []
  let sum = 0
  for (let i = 0; i < candles.length; i++) {
    const close = candles[i].close / 100
    sum += close
    if (i >= period) sum -= candles[i - period].close / 100
    result.push(sum / Math.min(i + 1, period))
  }
  return result
}

function buildSmaPath(values: (number | null)[], W: number, priceToY: (price: number) => number): string {
  if (values.length < 2) return ''
  const slot = W / values.length
  const parts: string[] = []
  for (let i = 0; i < values.length; i++) {
    const v = values[i]
    if (v === null || !Number.isFinite(v)) continue
    const x = i * slot + slot / 2
    const y = priceToY(v)
    parts.push(`${parts.length === 0 ? 'M' : 'L'}${x.toFixed(2)},${y.toFixed(2)}`)
  }
  return parts.join(' ')
}

function clampPriceScale(next: number): number {
  return Math.max(MIN_PRICE_SCALE, Math.min(MAX_PRICE_SCALE, Number(next.toFixed(3))))
}

async function loadSeriesForRange(
  ticker: string,
  interval: '1m' | '5m' | '1h',
  limit: number,
  signal: AbortSignal | undefined,
  force: boolean,
): Promise<{ candles: CandleDto[]; indicative: boolean }> {
  const series = await fetchMarketSeriesCached(ticker, interval, limit, signal, { force })
  const candles = Array.isArray(series.candles) ? series.candles : []
  return { candles, indicative: Boolean(series.indicative) && candles.length > 0 }
}

export function PriceChart({ meme }: { meme: Meme | MarketInstrument }) {
  const { status, isLive, isDemo } = useExchange()
  const clipId = useId()
  const [range, setRange] = useState<ChartRange>('live')
  const [candles, setCandles] = useState<CandleDto[]>([])
  const [isIndicativeSeries, setIsIndicativeSeries] = useState(false)
  const [liveCandles, setLiveCandles] = useState<CandleDto[]>([])
  const [candlesRange, setCandlesRange] = useState<string | null>(null)
  const [chartLoading, setChartLoading] = useState(false)
  const [chartError, setChartError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)
  const [hoverIdx, setHoverIdx] = useState<number | null>(null)
  const [viewWindow, setViewWindow] = useState<{ start: number; end: number } | null>(null)
  const [priceScale, setPriceScale] = useState<number>(1)
  const [plotSize, setPlotSize] = useState<{ width: number; height: number }>({ width: 680, height: 300 })
  const plotRef = useRef<HTMLDivElement | null>(null)
  const panStateRef = useRef<{ startX: number; origStart: number; origEnd: number } | null>(null)
  const lastTrackedPriceRef = useRef<number>(meme.price)
  const rangeIndicator = useSlidingIndicator<HTMLDivElement>([range])

  const candlesKey = `${meme.ticker}:${range}`

  useEffect(() => {
    setViewWindow(null)
    setHoverIdx(null)
    setPriceScale(1)
    setLiveCandles([])
    lastTrackedPriceRef.current = meme.price
  }, [candlesKey])

  useEffect(() => {
    const el = plotRef.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const update = () => {
      const rect = el.getBoundingClientRect()
      if (rect.width > 40 && rect.height > 40) {
        setPlotSize({ width: Math.round(rect.width), height: Math.round(rect.height) })
      }
    }
    update()
    const observer = new ResizeObserver(update)
    observer.observe(el)
    return () => observer.disconnect()
  }, [])

  // Загружаем свечи сделок из market-data-service; если сделок нет — индикативную серию по хайпу.
  useEffect(() => {
    if (!isLive || isDemo) {
      setCandles([])
      setIsIndicativeSeries(false)
      setCandlesRange(null)
      setChartLoading(false)
      setChartError(null)
      return
    }
    const controller = new AbortController()
    setChartLoading(true)
    setChartError(null)
    const { interval, limit } = RANGE_TO_CANDLE[range]
    loadSeriesForRange(meme.ticker, interval, limit, controller.signal, attempt > 0)
      .then(({ candles: res, indicative }) => {
        if (controller.signal.aborted) return
        setCandles(res)
        setIsIndicativeSeries(indicative)
        setCandlesRange(candlesKey)
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) return
        setCandles([])
        setIsIndicativeSeries(false)
        setChartError(err instanceof Error ? err.message : 'Не удалось загрузить график.')
      })
      .finally(() => {
        if (!controller.signal.aborted) setChartLoading(false)
      })
    return () => controller.abort()
  }, [isLive, isDemo, meme.ticker, range, attempt, candlesKey])

  // Живой рефреш свечей (каждые 2.5с в Live, 5с в 1м, 8с в 15м, 15с в 1ч)
  useEffect(() => {
    if (!isLive || isDemo) return
    const { interval, limit, refreshMs } = RANGE_TO_CANDLE[range]
    let active = true
    const controller = new AbortController()
    const timer = window.setInterval(() => {
      if (typeof document !== 'undefined' && document.visibilityState !== 'visible') return
      loadSeriesForRange(meme.ticker, interval, limit, controller.signal, true)
        .then(({ candles: res, indicative }) => {
          if (!active || controller.signal.aborted) return
          setCandles(res)
          setIsIndicativeSeries(indicative)
          setCandlesRange(candlesKey)
          setChartError(null)
        })
        .catch(() => {
          // тихий фоновый рефреш
        })
    }, refreshMs)
    return () => {
      active = false
      controller.abort()
      window.clearInterval(timer)
    }
  }, [isLive, isDemo, meme.ticker, range, candlesKey])

  // В режиме Live мгновенно фиксируем тики цены meme.price в поток 5-секундных живых свечей
  useEffect(() => {
    if (!isLive || isDemo || range !== 'live' || !(meme.price > 0)) return
    const prevPrice = lastTrackedPriceRef.current
    if (prevPrice === meme.price && liveCandles.length > 0) return
    lastTrackedPriceRef.current = meme.price

    const nowMs = Date.now()
    const bucketMs = Math.floor(nowMs / LIVE_BAR_INTERVAL_MS) * LIVE_BAR_INTERVAL_MS
    const bucketIso = new Date(bucketMs).toISOString()
    const nextMinor = Math.round(meme.price * 100)
    const prevMinor = Math.round((prevPrice > 0 ? prevPrice : meme.price) * 100)

    setLiveCandles((prev) => {
      const last = prev[prev.length - 1]
      if (last && last.openTime === bucketIso) {
        return [
          ...prev.slice(0, -1),
          {
            ...last,
            close: nextMinor,
            high: Math.max(last.high, nextMinor),
            low: Math.min(last.low, nextMinor),
            trades: last.trades + 1,
          },
        ]
      }
      const openMinor = last ? last.close : prevMinor
      return [
        ...prev.slice(-30),
        {
          ticker: meme.ticker,
          interval: '1m',
          openTime: bucketIso,
          open: openMinor,
          high: Math.max(openMinor, nextMinor),
          low: Math.min(openMinor, nextMinor),
          close: nextMinor,
          volume: 0,
          trades: 1,
        },
      ]
    })
  }, [isLive, isDemo, range, meme.price, meme.ticker, liveCandles.length])

  const listedAt = (meme as MarketInstrument).listedAt
  const listingSource = useMemo(
    () => ({ ticker: meme.ticker, price: meme.price, change24h: meme.change24h, listedAt }),
    [meme.ticker, meme.price, meme.change24h, listedAt],
  )
  const fullCandles = useMemo(() => {
    if (candlesRange !== candlesKey) return []
    if (!isLive || chartError) return candles
    if (chartLoading && candles.length === 0) return candles
    const withBase = isIndicativeSeries && candles.length >= 2
      ? candles
      : withListingBaseline(candles, listingSource, {
          mode: range === '1h' ? '24h' : 'listing',
          windowMs: RANGE_TO_CANDLE[range].windowMs,
        })
    return buildContinuousCandles(
      withBase,
      range === 'live' ? liveCandles : [],
      meme.price,
      RANGE_TO_CANDLE[range].windowMs,
    )
  }, [isLive, chartError, chartLoading, candles, isIndicativeSeries, liveCandles, candlesRange, candlesKey, listingSource, range, meme.price])

  const chartCandles = useMemo(() => {
    if (!viewWindow || fullCandles.length <= MIN_ZOOM_CANDLES) return fullCandles
    const start = Math.max(0, Math.min(viewWindow.start, fullCandles.length - MIN_ZOOM_CANDLES))
    const end = Math.min(fullCandles.length, Math.max(start + MIN_ZOOM_CANDLES, viewWindow.end))
    return fullCandles.slice(start, end)
  }, [fullCandles, viewWindow])

  const isZoomed = Boolean(
    viewWindow && fullCandles.length > MIN_ZOOM_CANDLES &&
    (viewWindow.start > 0 || viewWindow.end < fullCandles.length),
  )

  const zoomBy = useCallback(
    (factor: number, focusRatio = 0.5) => {
      const total = fullCandles.length
      if (total <= MIN_ZOOM_CANDLES) return
      const curStart = viewWindow ? Math.max(0, viewWindow.start) : 0
      const curEnd = viewWindow ? Math.min(total, viewWindow.end) : total
      const curSpan = curEnd - curStart
      const nextSpan = Math.max(
        MIN_ZOOM_CANDLES,
        Math.min(total, Math.round(curSpan * factor)),
      )
      if (nextSpan >= total) {
        setViewWindow(null)
        return
      }
      const anchor = curStart + curSpan * focusRatio
      let nextStart = Math.round(anchor - nextSpan * focusRatio)
      let nextEnd = nextStart + nextSpan
      if (nextStart < 0) {
        nextStart = 0
        nextEnd = nextSpan
      }
      if (nextEnd > total) {
        nextEnd = total
        nextStart = total - nextSpan
      }
      setViewWindow({ start: nextStart, end: nextEnd })
    },
    [fullCandles.length, viewWindow],
  )

  const values = useMemo(() => {
    if (isDemo) {
      const series = (meme as MarketInstrument).series
      if (Array.isArray(series) && series.length >= 2) return series
      const mappedRange = range === 'live' || range === '1m' || range === '15m' ? '1h' : '24h'
      return makeSeries(meme as Meme, mappedRange)
    }
    if (!isLive) return []
    if (chartCandles.length >= 2) return chartCandles.map((candle) => candle.close / 100)
    if (chartCandles.length === 1) return [chartCandles[0].open / 100, chartCandles[0].close / 100]
    return []
  }, [isDemo, isLive, chartCandles, meme, range])

  const rangeChange = useMemo(() => {
    if (values.length < 2) return meme.change24h
    const first = values[0]
    const last = values[values.length - 1]
    if (!(first > 0)) return meme.change24h
    return (last / first - 1) * 100
  }, [values, meme.change24h])

  const xLabels = useMemo(() => {
    if (isDemo) return DEMO_X_LABELS[range]
    if (!isLive) return []
    if (chartCandles.length >= 2) {
      const count = Math.min(5, chartCandles.length)
      const labels: string[] = []
      let prev = ''
      for (let i = 0; i < count; i++) {
        const idx = Math.round((i / (count - 1)) * (chartCandles.length - 1))
        const formatted = formatCandleAxisTime(chartCandles[idx].openTime, range)
        if (formatted && formatted !== prev) {
          labels.push(formatted)
          prev = formatted
        }
      }
      return labels
    }
    if (chartCandles.length === 1) return [formatCandleAxisTime(chartCandles[0].openTime, range)]
    return []
  }, [isDemo, isLive, chartCandles, range])

  const useCandles = isLive && !isDemo && chartCandles.length > 0
  const priceValues = useCandles
    ? [...chartCandles.flatMap((candle) => [candle.low / 100, candle.high / 100]), meme.price]
    : values

  const periodStats = useMemo(() => {
    if (!useCandles || fullCandles.length === 0) return null
    const high = Math.max(...fullCandles.map((c) => c.high / 100), meme.price)
    const low = Math.min(...fullCandles.map((c) => c.low / 100), meme.price)
    const vol = fullCandles.reduce((sum, c) => sum + c.volume, 0)
    return { high, low, vol }
  }, [useCandles, fullCandles, meme.price])

  const hasData = values.length >= 2
  const { top, bottom, step, ticks } = useMemo(() => {
    if (useCandles) return computeCandleAxis(priceValues, 5, priceScale)
    const base = axisTicks(priceValues.length > 0 ? priceValues : [0, 1])
    return { ...base, step: (base.top - base.bottom) / 3 }
  }, [useCandles, priceValues, priceScale])

  const W = plotSize.width
  const H = plotSize.height
  const padTop = 10
  const padBottom = useCandles ? Math.round(H * 0.2) : 10
  const priceH = Math.max(40, H - padTop - padBottom)

  const priceToY = (price: number) => {
    const ratio = (price - bottom) / Math.max(top - bottom, 1e-6)
    return padTop + (1 - ratio) * priceH
  }

  const maxVolume = useMemo(
    () => Math.max(1, ...chartCandles.map((c) => c.volume)),
    [chartCandles],
  )

  const ma7 = useMemo(() => (useCandles ? computeSmaSeries(chartCandles, 7) : []), [useCandles, chartCandles])
  const ma25 = useMemo(() => (useCandles ? computeSmaSeries(chartCandles, 25) : []), [useCandles, chartCandles])
  const ma7Path = useMemo(() => buildSmaPath(ma7, W, priceToY), [ma7, W, bottom, top, priceH])
  const ma25Path = useMemo(() => buildSmaPath(ma25, W, priceToY), [ma25, W, bottom, top, priceH])

  const activeCandleIdx = useMemo(() => {
    if (!useCandles || chartCandles.length === 0) return -1
    return hoverIdx !== null && hoverIdx >= 0 && hoverIdx < chartCandles.length
      ? hoverIdx
      : chartCandles.length - 1
  }, [useCandles, chartCandles.length, hoverIdx])

  const activeCandle = activeCandleIdx >= 0 ? chartCandles[activeCandleIdx] : null
  const activeMa7 = activeCandleIdx >= 0 ? ma7[activeCandleIdx] : null
  const activeMa25 = activeCandleIdx >= 0 ? ma25[activeCandleIdx] : null

  const pts = values.map((v, i) => [
    (i / Math.max(1, values.length - 1)) * W,
    priceToY(v),
  ] as const)
  const line = pts.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(2)},${y.toFixed(2)}`).join(' ')
  const dir = changeDirection(rangeChange)
  const rangeLabel = CHART_RANGES.find((r) => r.id === range)?.label ?? range
  const showChart = isDemo || hasData

  const handleMouseMove = (e: MouseEvent<HTMLDivElement>) => {
    if (!useCandles || chartCandles.length === 0) return
    const rect = e.currentTarget.getBoundingClientRect()
    if (rect.width <= 0) return

    if (panStateRef.current && fullCandles.length > MIN_ZOOM_CANDLES) {
      const { startX, origStart, origEnd } = panStateRef.current
      const span = origEnd - origStart
      const dx = e.clientX - startX
      const shift = Math.round((-dx / rect.width) * span)
      let nextStart = origStart + shift
      let nextEnd = origEnd + shift
      if (nextStart < 0) {
        nextStart = 0
        nextEnd = span
      }
      if (nextEnd > fullCandles.length) {
        nextEnd = fullCandles.length
        nextStart = fullCandles.length - span
      }
      setViewWindow({ start: nextStart, end: nextEnd })
      return
    }

    const relX = Math.max(0, Math.min(rect.width, e.clientX - rect.left))
    const idx = Math.min(
      chartCandles.length - 1,
      Math.max(0, Math.floor((relX / rect.width) * chartCandles.length)),
    )
    setHoverIdx(idx)
  }

  // React вешает onWheel пассивно на корень, поэтому preventDefault там игнорируется.
  // Для зума нужен нативный не-пассивный слушатель на самом графике.
  const wheelHandlerRef = useRef<(e: globalThis.WheelEvent) => void>(() => {})
  wheelHandlerRef.current = (e: globalThis.WheelEvent) => {
    if (!useCandles || fullCandles.length <= MIN_ZOOM_CANDLES) return
    e.preventDefault()
    const el = plotRef.current
    if (!el) return
    const rect = el.getBoundingClientRect()
    const focusRatio = rect.width > 0 ? Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)) : 0.5
    zoomBy(e.deltaY < 0 ? 0.78 : 1.28, focusRatio)
  }

  useEffect(() => {
    const el = plotRef.current
    if (!el || !showChart) return
    const onWheel = (e: globalThis.WheelEvent) => wheelHandlerRef.current(e)
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => el.removeEventListener('wheel', onWheel)
  }, [range, showChart])

  const handlePlotKeyDown = (e: ReactKeyboardEvent<HTMLDivElement>) => {
    if (!useCandles || fullCandles.length <= MIN_ZOOM_CANDLES) return
    if (e.key === '+' || e.key === '=') {
      e.preventDefault()
      zoomBy(0.8, 0.5)
      return
    }
    if (e.key === '-' || e.key === '_') {
      e.preventDefault()
      zoomBy(1.25, 0.5)
      return
    }
    if (e.key === 'Home' || e.key === '0') {
      e.preventDefault()
      setViewWindow(null)
      setPriceScale(1)
      return
    }
    if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && viewWindow) {
      e.preventDefault()
      const span = viewWindow.end - viewWindow.start
      const step = Math.max(1, Math.round(span * 0.1)) * (e.key === 'ArrowLeft' ? -1 : 1)
      let nextStart = viewWindow.start + step
      let nextEnd = viewWindow.end + step
      if (nextStart < 0) {
        nextStart = 0
        nextEnd = span
      }
      if (nextEnd > fullCandles.length) {
        nextEnd = fullCandles.length
        nextStart = fullCandles.length - span
      }
      setViewWindow({ start: nextStart, end: nextEnd })
    }
  }

  const yAxisCleanupRef = useRef<(() => void) | null>(null)
  useEffect(() => () => yAxisCleanupRef.current?.(), [])

  const handlePlotPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!isZoomed || !viewWindow) return
    panStateRef.current = {
      startX: e.clientX,
      origStart: viewWindow.start,
      origEnd: viewWindow.end,
    }
    e.currentTarget.setPointerCapture?.(e.pointerId)
  }

  const handlePlotPointerUp = () => {
    panStateRef.current = null
  }

  const handleYAxisPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!useCandles) return
    e.preventDefault()
    const startY = e.clientY
    const startScale = priceScale
    const onMove = (moveEvent: PointerEvent) => {
      const dy = moveEvent.clientY - startY
      setPriceScale(clampPriceScale(startScale * Math.exp(dy * 0.008)))
    }
    const cleanup = () => {
      window.removeEventListener('pointermove', onMove)
      window.removeEventListener('pointerup', onUp)
      if (yAxisCleanupRef.current === cleanup) yAxisCleanupRef.current = null
    }
    const onUp = () => cleanup()
    yAxisCleanupRef.current?.()
    yAxisCleanupRef.current = cleanup
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onUp)
  }

  const handleYAxisWheel = (e: ReactWheelEvent<HTMLDivElement>) => {
    if (!useCandles) return
    e.preventDefault()
    setPriceScale((prev) => clampPriceScale(prev * (e.deltaY > 0 ? 1.15 : 0.87)))
  }

  const currentPriceY = priceToY(meme.price)
  const clampedPriceY = Math.max(padTop, Math.min(padTop + priceH, currentPriceY))
  const priceTagTopPct = ((clampedPriceY / H) * 100).toFixed(2)

  return (
    <div className="chart">
      <div className="chart__head">
        <div className="chart__price">
          <span key={meme.price} className="chart__value chart__value--pulse">{formatPrice(meme.price)}</span>
          <span className={`change change--${dir}`}>{formatChange(rangeChange)}</span>
          {range === 'live' && isLive && (
            <span className="live-pill" aria-label="Поток в реальном времени">
              <span className="live-pill__dot" aria-hidden="true" />
              LIVE
            </span>
          )}
        </div>
        {periodStats && (
          <div className="chart__stats mono">
            <span>Макс <strong>{formatPrice(periodStats.high)}</strong></span>
            <span>Мин <strong>{formatPrice(periodStats.low)}</strong></span>
            {isIndicativeSeries
              ? <span>Источник <strong>MM / хайп</strong></span>
              : <span>Объём <strong>{formatInt(periodStats.vol)}</strong></span>}
          </div>
        )}
      </div>

      <div className="chart__toolbar">
        <div ref={rangeIndicator.ref} className="seg seg--sliding" role="group" aria-label="Период графика">
          {CHART_RANGES.map((r) => (
            <button
              key={r.id}
              type="button"
              className="seg__btn seg__btn--sm"
              aria-pressed={range === r.id}
              onClick={() => {
                setRange(r.id)
                setAttempt(0)
                setHoverIdx(null)
                setViewWindow(null)
                setPriceScale(1)
              }}
            >
              {r.label}
            </button>
          ))}
        </div>
      </div>

      {showChart ? (
        <div className={useCandles ? 'chart-terminal' : ''}>
          {useCandles && activeCandle && (
            <div className="chart-terminal__legend mono">
              <span className="chart-terminal__time">{formatTooltipTime(activeCandle.openTime)}</span>
              <span>O <b>{formatPrice(activeCandle.open / 100)}</b></span>
              <span>H <b>{formatPrice(activeCandle.high / 100)}</b></span>
              <span>L <b>{formatPrice(activeCandle.low / 100)}</b></span>
              <span>
                C{' '}
                <b className={activeCandle.close >= activeCandle.open ? 'is-up' : 'is-down'}>
                  {formatPrice(activeCandle.close / 100)}
                </b>
              </span>
              {isIndicativeSeries
                ? <span>MM / хайп</span>
                : <span>V <b>{formatInt(activeCandle.volume)}</b></span>}
              {activeMa7 !== null && <span className="ma--7">MA(7) {formatPrice(activeMa7)}</span>}
              {activeMa25 !== null && <span className="ma--25">MA(25) {formatPrice(activeMa25)}</span>}
            </div>
          )}
          <div className="chart__body">
            <div
              className={`chart__plot${isZoomed ? ' chart__plot--pannable' : ''}`}
              key={range}
              ref={plotRef}
              tabIndex={0}
              role="group"
              aria-label={`Управление графиком ${meme.ticker}: + и − масштаб, стрелки сдвиг, Home сброс`}
              onKeyDown={handlePlotKeyDown}
              onMouseMove={handleMouseMove}
              onMouseLeave={() => {
                setHoverIdx(null)
                panStateRef.current = null
              }}
              onPointerDown={handlePlotPointerDown}
              onPointerUp={handlePlotPointerUp}
              onPointerCancel={handlePlotPointerUp}
            >
              <svg
                viewBox={`0 0 ${W} ${H}`}
                preserveAspectRatio="none"
                role="img"
                aria-label={`Свечи ${meme.ticker}, диапазон ${rangeLabel}${isDemo ? ', демо-данные' : ''}`}
              >
                <defs>
                  <clipPath id={clipId}>
                    <rect x="0" y={padTop} width={W} height={priceH} />
                  </clipPath>
                </defs>
                {[0, 0.25, 0.5, 0.75, 1].map((p) => {
                  const y = padTop + p * priceH
                  return <line key={p} x1="0" x2={W} y1={y} y2={y} className="chart__grid" />
                })}
                {[0.2, 0.4, 0.6, 0.8].map((p) => {
                  const x = p * W
                  return <line key={p} x1={x} x2={x} y1={padTop} y2={H} className="chart__grid" />
                })}

                {useCandles ? (
                  <>
                    <line
                      x1="0"
                      x2={W}
                      y1={padTop + priceH + 4}
                      y2={padTop + priceH + 4}
                      className="chart__vol-divider"
                    />
                    <g clipPath={`url(#${clipId})`}>
                      {ma25Path && <path d={ma25Path} className="chart__ma chart__ma--25" />}
                      {ma7Path && <path d={ma7Path} className="chart__ma chart__ma--7" />}
                      <line
                        x1="0"
                        x2={W}
                        y1={clampedPriceY}
                        y2={clampedPriceY}
                        className={`chart__spot-line ${dir === 'down' ? 'chart__spot-line--down' : 'chart__spot-line--up'}`}
                      />
                      {chartCandles.map((candle, index) => {
                        const slot = W / chartCandles.length
                        const x = index * slot + slot / 2
                        const candleWidth = Math.max(4, Math.min(slot * 0.66, 16))
                        const openY = priceToY(candle.open / 100)
                        const closeY = priceToY(candle.close / 100)
                        const highY = priceToY(candle.high / 100)
                        const lowY = priceToY(candle.low / 100)
                        const up = candle.close >= candle.open
                        const bodyY = Math.min(openY, closeY)
                        const bodyHeight = Math.max(Math.abs(closeY - openY), 2)
                        const isHovered = hoverIdx === index
                        return (
                          <g
                            key={`${candle.openTime}-${candle.interval}-${index}`}
                            className={isHovered ? 'chart__bar-group is-hovered' : 'chart__bar-group'}
                          >
                            <line
                              className={`chart__wick ${up ? 'chart__wick--up' : 'chart__wick--down'}`}
                              x1={x}
                              x2={x}
                              y1={highY}
                              y2={lowY}
                            />
                            <rect
                              className={`chart__candle ${up ? 'chart__candle--up' : 'chart__candle--down'}`}
                              x={x - candleWidth / 2}
                              y={bodyY}
                              width={candleWidth}
                              height={bodyHeight}
                            />
                          </g>
                        )
                      })}
                    </g>
                    {chartCandles.map((candle, index) => {
                      const slot = W / chartCandles.length
                      const x = index * slot + slot / 2
                      const candleWidth = Math.max(4, Math.min(slot * 0.66, 16))
                      const up = candle.close >= candle.open
                      const volH = candle.volume > 0 ? Math.max(3, (candle.volume / maxVolume) * (padBottom - 10)) : 0
                      if (volH <= 0) return null
                      return (
                        <rect
                          key={`vol-${candle.openTime}-${index}`}
                          className={`chart__vol ${up ? 'chart__vol--up' : 'chart__vol--down'}`}
                          x={x - candleWidth / 2}
                          y={H - volH}
                          width={candleWidth}
                          height={volH}
                        />
                      )
                    })}
                    {hoverIdx !== null && chartCandles[hoverIdx] && (
                      (() => {
                        const slot = W / chartCandles.length
                        const hx = hoverIdx * slot + slot / 2
                        const hy = Math.max(padTop, Math.min(padTop + priceH, priceToY(chartCandles[hoverIdx].close / 100)))
                        return (
                          <g className="chart__crosshair" pointerEvents="none">
                            <line x1={hx} x2={hx} y1={0} y2={H} />
                            <line x1={0} x2={W} y1={hy} y2={hy} />
                            <circle cx={hx} cy={hy} r={3.5} />
                          </g>
                        )
                      })()
                    )}
                  </>
                ) : (
                  <>
                    <path d={`${line} L${W},${padTop + priceH} L0,${padTop + priceH} Z`} className="chart__area" />
                    <path d={line} className="chart__line" />
                  </>
                )}
              </svg>
              {useCandles && hoverIdx !== null && activeCandle && (
                <div
                  className={`chart__tooltip${hoverIdx > chartCandles.length * 0.72 ? ' chart__tooltip--left' : hoverIdx < chartCandles.length * 0.28 ? ' chart__tooltip--right' : ''}`}
                  style={{ left: `${((hoverIdx + 0.5) / chartCandles.length) * 100}%` }}
                  aria-hidden="true"
                >
                  <span className="chart__tooltip-time">{formatTooltipTime(activeCandle.openTime)}</span>
                  <strong>{formatPrice(activeCandle.close / 100)}</strong>
                  <span className={activeCandle.close >= activeCandle.open ? 'is-up' : 'is-down'}>
                    {activeCandle.close >= activeCandle.open ? '▲' : '▼'}
                  </span>
                </div>
              )}
            </div>
            <div
              className={`chart__y${useCandles ? ' chart__y--interactive' : ''}`}
              aria-hidden="true"
              title={useCandles ? 'Потяните вверх/вниз или прокрутите колёсико для сжатия/растягивания диапазона цены' : undefined}
              onPointerDown={handleYAxisPointerDown}
              onWheel={handleYAxisWheel}
              onDoubleClick={() => setPriceScale(1)}
            >
              {ticks.map((t, idx) => (
                <span key={`${idx}-${t}`}>{useCandles ? formatAxisPrice(t, step) : `${t} М`}</span>
              ))}
              {useCandles && (
                <span
                  className={`chart__y-spot ${dir === 'down' ? 'chart__y-spot--down' : 'chart__y-spot--up'}`}
                  style={{ top: `${priceTagTopPct}%` }}
                >
                  {formatAxisPrice(meme.price, step)}
                </span>
              )}
            </div>
          </div>
          <div className="chart__x" aria-hidden="true">{xLabels.map((l, idx) => <span key={`${idx}-${l}`}>{l}</span>)}</div>
        </div>
      ) : (
        <div className="chart chart--empty" role="status" aria-busy={chartLoading || status === 'loading'}>
          <span>
            {chartLoading || status === 'loading'
              ? 'Загружаем график…'
              : chartError || status === 'error'
                ? (chartError ?? 'Данные графика временно недоступны.')
                : 'Данных за выбранный период пока нет.'}
          </span>
          {!chartLoading && status !== 'loading' && (
            <button type="button" className="btn btn--sm" onClick={() => setAttempt((value) => value + 1)}>
              Повторить
            </button>
          )}
        </div>
      )}
    </div>
  )
}
