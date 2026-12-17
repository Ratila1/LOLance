import { useEffect, useMemo, useState } from 'react'
import { fetchCandles, type CandleDto } from '@/api/marketData'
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
  const { isLive } = useExchange()
  const [range, setRange] = useState<Range>('24h')
  const [candles, setCandles] = useState<CandleDto[]>([])

  useEffect(() => {
    if (!isLive) {
      setCandles([])
      return
    }
    const controller = new AbortController()
    const { interval, limit } = RANGE_TO_CANDLE[range]
    fetchCandles(meme.ticker, interval, limit, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) {
          setCandles(res)
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setCandles([])
        }
      })
    return () => controller.abort()
  }, [isLive, meme.ticker, range])

  const values = useMemo(() => {
    if (isLive && candles.length >= 2) {
      return candles.map((c) => c.close / 100)
    }
    if (isLive && candles.length === 1) {
      return [candles[0].open / 100, candles[0].close / 100]
    }
    return makeSeries(meme as Meme, range)
  }, [isLive, candles, meme, range])

  const xLabels = useMemo(() => {
    if (isLive && candles.length >= 2) {
      const idxs = [0, 0.25, 0.5, 0.75, 1].map((p) => Math.round(p * (candles.length - 1)))
      return idxs.map((i) => formatCandleAxisTime(candles[i].openTime, range))
    }
    return X_LABELS[range]
  }, [isLive, candles, range])

  const { top, bottom, ticks } = axisTicks(values)
  const pts = values.map((v, i) => [(i / (values.length - 1)) * 100, 100 - ((v - bottom) / (top - bottom)) * 100] as const)
  const line = pts.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(2)},${y.toFixed(2)}`).join(' ')
  const dir = changeDirection(meme.change24h)

  return (
    <div className="chart">
      <div className="chart__head">
        <div className="chart__price">
          <span className="chart__value">{formatPrice(meme.price)}</span>
          <span className={`change change--${dir}`}>{formatChange(meme.change24h)}</span>
        </div>
        <div className="seg" role="group" aria-label="Период графика">
          {RANGES.map((r) => (
            <button key={r.id} type="button" className="seg__btn seg__btn--sm" aria-pressed={range === r.id} onClick={() => setRange(r.id)}>
              {r.label}
            </button>
          ))}
        </div>
      </div>

      <div className="chart__body">
        <div className="chart__plot" key={range}>
          <svg viewBox="0 0 100 100" preserveAspectRatio="none" role="img" aria-label={`График учебной цены ${meme.ticker}, диапазон ${RANGES.find((r) => r.id === range)?.label}`}>
            {[0, 33.33, 66.66, 100].map((y) => <line key={y} x1="0" x2="100" y1={y} y2={y} className="chart__grid" />)}
            {[0, 20, 40, 60, 80, 100].map((x) => <line key={x} x1={x} x2={x} y1="0" y2="100" className="chart__grid" />)}
            <path d={`${line} L100,100 L0,100 Z`} className="chart__area" />
            <path d={line} className="chart__line" />
          </svg>
        </div>
        <div className="chart__y" aria-hidden="true">{ticks.map((t) => <span key={t}>{t} М</span>)}</div>
      </div>
      <div className="chart__x" aria-hidden="true">{xLabels.map((l, idx) => <span key={`${idx}-${l}`}>{l}</span>)}</div>
    </div>
  )
}
