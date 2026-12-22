import { useMemo } from 'react'
import { useExchange } from '@/store/ExchangeContext'
import { formatChange } from '@/utils/format'
import { Diamond } from '../ui/icons'

const MAX_TICKER_ITEMS = 24
const MIN_GROUP_ITEMS = 16
const SECONDS_PER_ITEM = 4

function Group({
  items,
  repeats,
  hidden = false,
}: {
  items: ReturnType<typeof useExchange>['instruments']
  repeats: number
  hidden?: boolean
}) {
  return (
    <ul className="ticker__group" aria-hidden={hidden || undefined}>
      {Array.from({ length: repeats }).flatMap((_, r) =>
        items.map((m) => (
          <li key={`${r}-${m.id}`} className="ticker__item" aria-hidden={r > 0 || undefined}>
            <span>{m.ticker}</span>
            <span>{formatChange(m.change24h)}</span>
            <Diamond className="ticker__sep" />
          </li>
        )),
      )}
    </ul>
  )
}

/**
 * Табло «Сводка / 24 ч»: строка бесконечно едет влево (две одинаковые группы + сдвиг на -50%).
 * Пауза при наведении/фокусе; при prefers-reduced-motion — статичная строка с прокруткой.
 */
export function Ticker({ compact = false }: { compact?: boolean }) {
  const { instruments, status, error, isDemo, isStale } = useExchange()
  const showDemo = isDemo

  const { items, repeats, durationSec } = useMemo(() => {
    const visible = instruments.length > MAX_TICKER_ITEMS
      ? [...instruments]
          .sort((a, b) => Math.abs(b.change24h) - Math.abs(a.change24h))
          .slice(0, MAX_TICKER_ITEMS)
      : instruments
    const rep = visible.length > 0 ? Math.max(1, Math.ceil(MIN_GROUP_ITEMS / visible.length)) : 1
    const totalGroupItems = visible.length * rep
    return {
      items: visible,
      repeats: rep,
      durationSec: Math.max(48, totalGroupItems * SECONDS_PER_ITEM),
    }
  }, [instruments])

  return (
    <section
      className={`ticker${compact ? ' ticker--compact' : ''}`}
      aria-label={`Сводка за 24 часа${showDemo ? ', демо-данные' : ''}${isStale ? ', данные могут быть устаревшими' : ''}`}
    >
      <div className="container ticker__inner">
        <span className="ticker__label"><Diamond />Сводка / 24 ч</span>
        {instruments.length === 0 ? (
          <div className="ticker__viewport">
            <div className="ticker__track ticker__track--static">
              {status === 'loading'
                ? 'Загрузка курсов…'
                : status === 'error'
                  ? `Курсы временно недоступны${error ? `: ${error}` : ''}`
                  : 'Демо-рынок'}
            </div>
          </div>
        ) : (
          <div className="ticker__viewport" tabIndex={0} aria-label="Бегущая строка с курсами мемов">
            <div className="ticker__track" style={{ animationDuration: `${durationSec}s` }}>
              <Group items={items} repeats={repeats} />
              <Group items={items} repeats={repeats} hidden />
            </div>
          </div>
        )}
        {showDemo && <span className="ticker__demo">Демо-рынок</span>}
        {isStale && !showDemo && <span className="ticker__demo">Данные могут быть устаревшими</span>}
      </div>
    </section>
  )
}