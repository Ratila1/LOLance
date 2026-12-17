import { useEffect, useMemo, useState } from 'react'
import { fetchCandlesCached, type CandleDto } from '@/api/marketData'
import { useExchange, type MarketInstrument } from '@/store/ExchangeContext'
import type { Meme } from '@/data/memes'
import { RANGES, X_LABELS, axisTicks, makeSeries, type Range } from '@/data/series'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'

const RANGE_TO_CANDLE: Record<Range, { interval: '1m' | '5m' | '1h'; limit: number }> = {
  '1h': { interval: '1m', limit: 60 },
  '24h': { interval: '5m', limit: 96 },
  '7d': { interval: '1h', limit: 168 },
  '30d': { interval: '1h', limit: 720 },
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
  const [chartLoading, setChartLoading] = useState(false)
  const [chartError, setChartError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (isDemo || !isLive) {
      setCandles([])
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

  const values = useMemo(() => {
    if (isDemo) {
      const series = (meme as MarketInstrument).series
      if (Array.isArray(series) && series.length >= 2) return series
      return makeSeries(meme as Meme, range)
    }
    if (!isLive) return []
    if (candles.length >= 2) return candles.map((candle) => candle.close / 100)
    if (candles.length === 1) return [candles[0].open / 100, candles[0].close / 100]
    return []
  }, [isDemo, isLive, candles, meme, range])

  const xLabels = useMemo(() => {
    if (isDemo) return X_LABELS[range]
    if (!isLive) return []
    if (candles.length >= 2) {
      const idxs = [0, 0.25, 0.5, 0.75, 1].map((p) => Math.round(p * (candles.length - 1)))
      return idxs.map((i) => formatCandleAxisTime(candles[i].openTime, range))
    }
    if (candles.length === 1) return [formatCandleAxisTime(candles[0].openTime, range), '']
    return []
  }, [isDemo, isLive, candles, range])

  const hasData = values.length >= 2
  const { top, bottom, ticks } = axisTicks(values.length > 0 ? values : [0, 1])
  const pts = values.map((v, i) => [(i / (values.length - 1)) * 100, 100 - ((v - bottom) / (top - bottom)) * 100] as const)
  const line = pts.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(2)},${y.toFixed(2)}`).join(' ')
  const dir = changeDirection(meme.change24h)
  const rangeLabel = RANGES.find((r) => r.id === range)?.label ?? range
  const showChart = isDemo || hasData

  return (
    <div className="chart">
      <div className="chart__head">
        <div className="chart__price">
          <span className="chart__value">{formatPrice(meme.price)}</span>
          <span className={`change change--${dir}`}>{formatChange(meme.change24h)}</span>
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
                aria-label={`График цены ${meme.ticker}, диапазон ${rangeLabel}${isDemo ? ', демо-данные' : ''}`}
              >
                {[0, 33.33, 66.66, 100].map((y) => <line key={y} x1="0" x2="100" y1={y} y2={y} className="chart__grid" />)}
                {[0, 20, 40, 60, 80, 100].map((x) => <line key={x} x1={x} x2={x} y1="0" y2="100" className="chart__grid" />)}
                <path d={`${line} L100,100 L0,100 Z`} className="chart__area" />
                <path d={line} className="chart__line" />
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
