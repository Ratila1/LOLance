import { MEMES } from '@/data/memes'
import { formatChange } from '@/utils/format'
import { Diamond } from '../ui/icons'

/** Полоса «Сводка / 24 ч». Статичная; на узких экранах прокручивается горизонтально. */
export function Ticker({ compact = false }: { compact?: boolean }) {
  return (
    <section className={`ticker${compact ? ' ticker--compact' : ''}`} aria-label="Сводка за 24 часа (демо-данные)">
      <div className="container ticker__inner">
        <span className="ticker__label"><Diamond />Сводка / 24 ч</span>
        {MEMES.map((m) => (
          <span key={m.id} className="ticker__item">
            <span>{m.ticker}</span>
            <span>{formatChange(m.change24h)}</span>
          </span>
        ))}
      </div>
    </section>
  )
}
