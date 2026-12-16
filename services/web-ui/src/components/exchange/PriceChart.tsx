import { useMemo, useState } from 'react'
import type { MarketInstrument } from '@/store/ExchangeContext'
import type { Meme } from '@/data/memes'
import { RANGES, X_LABELS, axisTicks, makeSeries, type Range } from '@/data/series'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'

export function PriceChart({ meme }: { meme: Meme | MarketInstrument }) {
  const [range, setRange] = useState<Range>('24h')
  const values = useMemo(() => makeSeries(meme as Meme, range), [meme, range])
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
      <div className="chart__x" aria-hidden="true">{X_LABELS[range].map((l) => <span key={l}>{l}</span>)}</div>
    </div>
  )
}
