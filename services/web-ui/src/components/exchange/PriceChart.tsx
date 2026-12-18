import { useEffect, useMemo, useState } from 'react'
import { fetchCandlesCached, type CandleDto } from '@/api/marketData'
import { useExchange, type MarketInstrument } from '@/store/ExchangeContext'
import type { Meme } from '@/data/memes'
import { RANGES, X_LABELS, axisTicks, makeSeries, type Range } from '@/data/series'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'
import { withListingBaseline } from '@/utils/listingSeries'

const RANGE_TO_CANDLE: Record<Range, { interval: '1m' | '5m' | '1h'; limit: number; windowMs: number }> = {
  '1h': { interval: '1m', limit: 60, windowMs: 60 * 60_000 },
  '24h': { interval: '5m', limit: 288, windowMs: 24 * 60 * 60_000 },
  '7d': { interval: '1h', limit: 168, windowMs: 7 * 24 * 60 * 60_000 },
  '30d': { interval: '1h', limit: 720, windowMs: 30 * 24 * 60 * 60_000 },
}

function formatCandleAxisTime(iso: string, range: Range): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  if (range === '7d' || range === '30d') {
    return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}`
  }
  return d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })
}

export function PriceChart({ meme }: { meme: Meme | MarketInstrument }) {
  const { status, isLive, isDemo } = useExchange()
  const [range, setRange] = useState<Range>('24h')
  const [candles, setCandles] = useState<CandleDto[]>([])
  const [candlesRange, setCandlesRange] = useState<string | null>(null)
  const [chartLoading, setChartLoading] = useState(false)
  const [chartError, setChartError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  const candlesKey = `${meme.ticker}:${range}`

  useEffect(() => {
    if (!isLive || isDemo) {
      setCandles([])
      setCandlesRange(null)
      setChartLoading(false)
      setChartError(null)
      return
    }
    const controller = new AbortController()
    setChartLoading(true)
    setChartError(null)
    const { interval, limit } = RANGE_TO_CANDLE[range]
    fetchCandlesCached(meme.ticker, interval, limit, controller.signal, { force: attempt > 0 })
      .then((res) => {
        if (controller.signal.aborted) return
        setCandles(Array.isArray(res) ? res : [])
        setCandlesRange(candlesKey)
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) return
        setCandles([])
        setChartError(err instanceof Error ? err.message : 'Не удалось загрузить график.')
      })
      .finally(() => {
        if (!controller.signal.aborted) setChartLoading(false)
      })
    return () => controller.abort()
  }, [isLive, isDemo, meme.ticker, range, attempt])

  const listedAt = (meme as MarketInstrument).listedAt
  const listingSource = useMemo(
    () => ({ ticker: meme.ticker, price: meme.price, change24h: meme.change24h, listedAt }),
    [meme.ticker, meme.price, meme.change24h, listedAt],
  )
  const chartCandles = useMemo(() => {
    if (candlesRange !== candlesKey) return []
    if (!isLive || chartError) return candles
    if (chartLoading && candles.length === 0) return candles
    return withListingBaseline(candles, listingSource, {
      mode: range === '24h' ? '24h' : 'listing',
      windowMs: RANGE_TO_CANDLE[range].windowMs,
    })
  }, [isLive, chartError, chartLoading, candles, candlesRange, candlesKey, listingSource, range])

  const values = useMemo(() => {
    if (isDemo) {
      const series = (meme as MarketInstrument).series
      if (Array.isArray(series) && series.length >= 2) return series
      return makeSeries(meme as Meme, range)
    }
    if (!isLive) return []
    if (chartCandles.length >= 2) return chartCandles.map((candle) => candle.close / 100)
    if (chartCandles.length === 1) return [chartCandles[0].open / 100, chartCandles[0].close / 100]
    return []
  }, [isDemo, isLive, chartCandles, meme, range])

  const rangeChange = useMemo(() => {
    if (range === '24h') return meme.change24h
    if (values.length < 2) return meme.change24h
    const first = values[0]
    const last = values[values.length - 1]
    if (!(first > 0)) return meme.change24h
    return (last / first - 1) * 100
  }, [range, values, meme.change24h])

  const xLabels = useMemo(() => {
    if (isDemo) return X_LABELS[range]
    if (!isLive) return []
    if (chartCandles.length >= 2) {
      const idxs = [0, 0.25, 0.5, 0.75, 1].map((p) => Math.round(p * (chartCandles.length - 1)))
      return idxs.map((i) => formatCandleAxisTime(chartCandles[i].openTime, range))
    }
    if (chartCandles.length === 1) return [formatCandleAxisTime(chartCandles[0].openTime, range), '']
    return []
  }, [isDemo, isLive, chartCandles, range])

  const useCandles = isLive && !isDemo && chartCandles.length > 0
  const priceValues = useCandles
    ? chartCandles.flatMap((candle) => [candle.low / 100, candle.high / 100])
    : values

  const hasData = values.length >= 2
  const { top, bottom, ticks } = axisTicks(priceValues.length > 0 ? priceValues : [0, 1])
  const priceToY = (price: number) => 100 - ((price - bottom) / (top - bottom)) * 100
  const pts = values.map((v, i) => [(i / (values.length - 1)) * 100, 100 - ((v - bottom) / (top - bottom)) * 100] as const)
  const line = pts.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(2)},${y.toFixed(2)}`).join(' ')
  const dir = changeDirection(rangeChange)
  const rangeLabel = RANGES.find((r) => r.id === range)?.label ?? range
  const showChart = isDemo || hasData

  return (
    <div className="chart">
      <div className="chart__head">
        <div className="chart__price">
          <span className="chart__value">{formatPrice(meme.price)}</span>
          <span className={`change change--${dir}`}>{formatChange(rangeChange)}</span>
        </div>
        <div className="seg" role="group" aria-label="Период графика">
          {RANGES.map((r) => (
            <button
              key={r.id}
              type="button"
              className="seg__btn seg__btn--sm"
              aria-pressed={range === r.id}
              onClick={() => {
                setRange(r.id)
                setAttempt(0)
              }}
            >
              {r.label}
            </button>
          ))}
        </div>
      </div>

      {showChart ? (
        <>
          <div className="chart__body">
            <div className="chart__plot" key={range}>
              <svg
                viewBox="0 0 100 100"
                preserveAspectRatio="none"
                role="img"
                aria-label={`Свечи ${meme.ticker}, диапазон ${rangeLabel}${isDemo ? ', демо-данные' : ''}`}
              >
                {[0, 33.33, 66.66, 100].map((y) => <line key={y} x1="0" x2="100" y1={y} y2={y} className="chart__grid" />)}
                {[0, 20, 40, 60, 80, 100].map((x) => <line key={x} x1={x} x2={x} y1="0" y2="100" className="chart__grid" />)}
                {useCandles ? (
                  <>
                    {chartCandles.map((candle, index) => {
                      const slot = 100 / chartCandles.length
                      const x = index * slot + slot / 2
                      const width = Math.min(slot * 0.7, 6)
                      const openY = priceToY(candle.open / 100)
                      const closeY = priceToY(candle.close / 100)
                      const highY = priceToY(candle.high / 100)
                      const lowY = priceToY(candle.low / 100)
                      const up = candle.close >= candle.open
                      const bodyY = Math.min(openY, closeY)
                      const bodyHeight = Math.max(Math.abs(closeY - openY), 1)
                      return (
                        <g key={`${candle.openTime}-${candle.interval}-${index}`}>
                          <line
                            className={`chart__wick ${up ? 'chart__wick--up' : 'chart__wick--down'}`}
                            x1={x}
                            x2={x}
                            y1={highY}
                            y2={lowY}
                          />
                          <rect
                            className={`chart__candle ${up ? 'chart__candle--up' : 'chart__candle--down'}`}
                            x={x - width / 2}
                            y={bodyY}
                            width={width}
                            height={bodyHeight}
                          />
                        </g>
                      )
                    })}
                  </>
                ) : (
                  <>
                    <path d={`${line} L100,100 L0,100 Z`} className="chart__area" />
                    <path d={line} className="chart__line" />
                  </>
                )}
              </svg>
            </div>
            <div className="chart__y" aria-hidden="true">{ticks.map((t) => <span key={t}>{t} М</span>)}</div>
          </div>
          <div className="chart__x" aria-hidden="true">{xLabels.map((l, idx) => <span key={`${idx}-${l}`}>{l}</span>)}</div>
        </>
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
