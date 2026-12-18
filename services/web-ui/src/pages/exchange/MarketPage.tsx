import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard, MemeCell, StatTiles } from '@/components/exchange/parts'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { MemeImage } from '@/components/ui/MemeImage'
import { ArrowDown, ArrowUp, SearchIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { Sparkline } from '@/components/ui/Sparkline'
import { useExchange } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatPrice, plural } from '@/utils/format'

function MarketSkeleton() {
  return (
    <div className="table-scroll">
      <table className="data-table market-table" aria-busy="true">
        <caption className="sr-only">Загрузка котировок</caption>
        <thead>
          <tr>
            <th scope="col">Мем</th>
            <th scope="col">Цена</th>
            <th scope="col">За 24 ч</th>
            <th scope="col" colSpan={2}>Сигнал</th>
            <th scope="col" className="col-right">Уведомл.</th>
          </tr>
        </thead>
        <tbody>
          {Array.from({ length: 5 }).map((_, row) => (
            <tr key={row}>
              {Array.from({ length: 5 }).map((_, cell) => (
                <td key={cell}>
                  <span className="skeleton" />
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function MarketError({ message, onRetry }: { message: string | null; onRetry: () => void }) {
  return (
    <div className="empty-state" role="alert">
      <p className="empty-state__title">Биржу не удалось загрузить</p>
      <p className="empty-state__text">{message ?? 'Проверьте соединение и повторите попытку.'}</p>
      <button type="button" className="btn btn--primary" onClick={onRetry}>
        Повторить
      </button>
    </div>
  )
}

export default function MarketPage() {
  const { status, error, isLive, isDemo, isStale, seriesLoading, instruments, retryMarket } = useExchange()
  const [query, setQuery] = useState('')
  const [mode, setMode] = useState<'all' | 'up' | 'down'>('all')

  const loading = status === 'loading'
  const failed = status === 'error'

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase()
    return instruments.filter(
      (m) =>
        (!q || m.name.toLowerCase().includes(q) || m.ticker.toLowerCase().includes(q)) &&
        (mode === 'all' || (mode === 'up' ? m.change24h > 0 : m.change24h < 0)),
    )
  }, [instruments, query, mode])

  const leader = useMemo(() => {
    if (instruments.length === 0) return null
    return [...instruments].sort((a, b) => b.change24h - a.change24h)[0]
  }, [instruments])

  const memeOfDay = leader ?? instruments[0]
  const showTable = !loading && !(failed && instruments.length === 0)
  const modeLabel = isDemo ? 'Демо-котировки' : isLive ? 'Биржевые котировки' : 'Данные недоступны'

  return (
    <ExchangeShell label="01 / Биржа" title="Рынок мемов" lead="Следите за котировками и находите мемы, которые обсуждают сейчас.">
      {isDemo && (
        <div className="notice notice--demo" role="status">
          <strong>Демо-режим.</strong> Котировки и заявки учебные: они не отправляются на биржу. Для реальных данных проверьте подключение.
        </div>
      )}
      {isStale && (
        <div className="notice notice--warn" role="status">
          Не удалось обновить данные: {error ?? 'неизвестная ошибка'}. Показаны последние успешные котировки.
        </div>
      )}

      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="quotes-title">
              <CardLabel>01 / Котировки</CardLabel>
              <h2 id="quotes-title" className="section-title card-heading">Все мемы</h2>
              <div className="filters">
                <label className="filter filter--search">
                  <SearchIcon width={12} height={12} /><span className="sr-only">Поиск мема</span>
                  <input type="search" placeholder="Поиск мема" value={query} onChange={(e) => setQuery(e.target.value)} />
                </label>
                <label className="filter"><span className="sr-only">Фильтр по динамике</span>
                  <select value={mode} onChange={(e) => setMode(e.target.value as typeof mode)}>
                    <option value="all">Все мемы</option><option value="up">Растут</option><option value="down">Снижаются</option>
                  </select>
                </label>
                <span className="filter filter--static">За 24 часа</span>
              </div>

              {loading ? (
                <MarketSkeleton />
              ) : showTable ? (
                <div className="table-scroll">
                  <table className="data-table market-table" aria-busy={seriesLoading || undefined}>
                    <caption className="sr-only">Котировки мемов</caption>
                    <thead><tr><th scope="col">Мем</th><th scope="col">Цена</th><th scope="col">За 24 ч</th><th scope="col" colSpan={2}>Сигнал</th><th scope="col" className="col-right">Уведомл.</th></tr></thead>
                    <tbody>
                      {rows.map((m) => {
                        const dir = changeDirection(m.change24h)
                        return (
                          <tr key={m.id}>
                            <td><Link to={`/exchange/meme/${m.id}`} className="row-link"><MemeCell meme={m} withTicker={false} /><span className="sr-only">{m.name} / {m.ticker}</span></Link></td>
                            <td className="price">{formatPrice(m.price)}</td>
                            <td className={`change change--${dir}`}>{formatChange(m.change24h)}</td>
                            <td className="signal"><span className={`change change--${dir}`}>{dir === 'down' ? <ArrowDown width={11} height={11} /> : <ArrowUp width={11} height={11} />}{dir === 'down' ? 'Снижение' : 'Рост'}</span></td>
                            <td className="col-spark">
                              <Sparkline values={m.series} direction={dir} label={`Динамика ${m.ticker} за 24 часа`} />
                            </td>
                            <td className="col-right"><TickerAlertButton ticker={m.ticker} compact /></td>
                          </tr>
                        )
                      })}
                      {rows.length === 0 && <tr><td colSpan={6} className="empty">Ничего не найдено. Попробуйте другой запрос.</td></tr>}
                    </tbody>
                  </table>
                </div>
              ) : (
                <MarketError message={error} onRetry={() => void retryMarket()} />
              )}

              <p className="table-note mono">
                {loading ? 'Загружаем данные…' : failed && instruments.length === 0 ? 'Данные недоступны' : `${rows.length} ${plural(rows.length, ['мем', 'мема', 'мемов'])} · ${modeLabel}`}
              </p>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Мемов на рынке', value: loading ? '—' : String(instruments.length), lime: true },
              { label: 'Лидер суток', value: loading || !leader ? '—' : `${leader.ticker} ${formatChange(leader.change24h)}` },
              { label: 'Режим', value: loading ? 'Загрузка' : isDemo ? 'Демо' : isLive ? 'Биржа' : 'Нет данных' },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          {!loading && !(failed && instruments.length === 0) && memeOfDay && (
            <InfoCard label="В тренде" icon="star" title="Мем дня" delay={60}>
              <div className="media-frame meme-hero">
                <MemeImage
                  src={memeOfDay.imageUrl}
                  alt={memeOfDay.name}
                  className="meme-hero__media"
                  imgClassName="meme-hero__media"
                  fallback={<div className="meme-hero__fallback"><span>{memeOfDay.ticker}</span></div>}
                />
              </div>
              <p className="aside-name">{memeOfDay.name} / {memeOfDay.ticker}</p>
              <p className="aside-meta">{formatPrice(memeOfDay.price)} · {formatChange(memeOfDay.change24h)} за сутки</p>
              <div className="aside-action"><ButtonLink to={`/exchange/meme/${memeOfDay.id}`} variant="primary" size="md" icon="arrow-up-right">Открыть карточку</ButtonLink></div>
            </InfoCard>
          )}
          <InfoCard label="Подсказка" title="Как читать рынок" delay={140}>
            <p className="aside-text">Изменение показывает, как сдвинулась цена за последние 24 часа. Спарклайн строится по реальным свечам; если истории нет, показывается «нет данных».</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}