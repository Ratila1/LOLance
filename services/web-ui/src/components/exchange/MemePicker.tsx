import { useMemo, useState } from 'react'
import type { MarketInstrument } from '@/store/ExchangeContext'
import { useExchange } from '@/store/ExchangeContext'
import { MemeTile } from '@/components/ui/MemeTile'
import { SearchIcon } from '@/components/ui/icons'
import { changeDirection, formatChange, formatPrice, plural } from '@/utils/format'

interface MemePickerProps {
  onSelect: (instrument: MarketInstrument) => void
  autoFocus?: boolean
}

export function MemePicker({ onSelect, autoFocus = false }: MemePickerProps) {
  const { status, error, loading, instruments, retryMarket } = useExchange()
  const [query, setQuery] = useState('')

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    return instruments.filter(
      (m) =>
        !q ||
        m.name.toLowerCase().includes(q) ||
        m.ticker.toLowerCase().includes(q) ||
        m.id.toLowerCase().includes(q),
    )
  }, [instruments, query])

  if (loading) {
    return <div className="picker-state" role="status">Загружаем список мемов…</div>
  }
  if (status === 'error' && instruments.length === 0) {
    return (
      <div className="empty-state" role="alert">
        <p className="empty-state__title">Список мемов недоступен</p>
        <p className="empty-state__text">{error ?? 'Проверьте соединение и повторите попытку.'}</p>
        <button type="button" className="btn btn--primary" onClick={() => void retryMarket()}>
          Повторить
        </button>
      </div>
    )
  }
  if (instruments.length === 0) {
    return <div className="empty-state">На бирже пока нет мемов.</div>
  }

  return (
    <div className="meme-picker">
      <label className="meme-picker__search">
        <SearchIcon width={14} height={14} />
        <span className="sr-only">Поиск мема</span>
        <input
          type="search"
          placeholder="Поиск по названию или тикеру"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          autoFocus={autoFocus}
        />
      </label>
      <p className="meme-picker__count mono">
        {filtered.length} {plural(filtered.length, ['мем', 'мема', 'мемов'])}
      </p>
      {filtered.length === 0 ? (
        <p className="empty">Ничего не найдено.</p>
      ) : (
        <ul className="meme-picker__list">
          {filtered.map((m) => {
            const dir = changeDirection(m.change24h)
            return (
              <li key={m.id}>
                <button type="button" className="meme-picker__item" onClick={() => onSelect(m)}>
                  <MemeTile id={m.id} imageUrl={m.imageUrl} />
                  <span className="meme-picker__meta">
                    <span className="meme-picker__name">{m.name}</span>
                    <span className="meme-picker__ticker">{m.ticker}</span>
                  </span>
                  <span className="meme-picker__quote">
                    <span>{formatPrice(m.price)}</span>
                    <span className={`change change--${dir}`}>{formatChange(m.change24h)}</span>
                  </span>
                </button>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
