import { useExchange } from '@/store/ExchangeContext'
import { formatChange } from '@/utils/format'
import { Diamond } from '../ui/icons'

const REPEATS = 4 // сколько раз повторить набор внутри одной группы, чтобы хватало на широкий экран

function Group({ hidden = false }: { hidden?: boolean }) {
  const { instruments } = useExchange()
  return (
    <ul className="ticker__group" aria-hidden={hidden || undefined}>
      {Array.from({ length: REPEATS }).flatMap((_, r) =>
        instruments.map((m) => (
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
export function Ticker({ compact = false, demo = false }: { compact?: boolean; demo?: boolean }) {
  const { isLive } = useExchange()
  const showDemo = demo && !isLive
  return (
    <section className={`ticker${compact ? ' ticker--compact' : ''}`} aria-label="Сводка за 24 часа (демо-данные)">
      <div className="container ticker__inner">
        <span className="ticker__label"><Diamond />Сводка / 24 ч</span>
        <div className="ticker__viewport" tabIndex={0} aria-label="Бегущая строка с курсами мемов">
          <div className="ticker__track">
            <Group />
            <Group hidden />
          </div>
        </div>
        {showDemo && <span className="ticker__demo">Демо-рынок</span>}
      </div>
    </section>
  )
}
