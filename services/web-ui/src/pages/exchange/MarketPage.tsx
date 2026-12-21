import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard, MemeCell, StatTiles } from '@/components/exchange/parts'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { MemeImage } from '@/components/ui/MemeImage'
import { Pagination } from '@/components/ui/Pagination'
import { ArrowDown, ArrowUp, SearchIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { Sparkline } from '@/components/ui/Sparkline'
import type { Meme } from '@/data/memes'
import { makeSeries } from '@/data/series'
import { useExchange, type MarketInstrument, type MarketTimeframe } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatPrice, plural } from '@/utils/format'

const PAGE_SIZES = [10, 20, 50] as const
const DEFAULT_PAGE_SIZE = PAGE_SIZES[0]

const TIMEFRAMES: {
  id: MarketTimeframe
  label: string
  column: string
  leaderLabel: string
  sparkSuffix: string
}[] = [
  { id: 'realtime', label: 'Реальное время', column: 'Сейчас', leaderLabel: 'Лидер сейчас', sparkSuffix: 'в реальном времени' },
  { id: '1h', label: '1 час', column: 'За 1 ч', leaderLabel: 'Лидер часа', sparkSuffix: 'за 1 час' },
  { id: '24h', label: '24 часа', column: 'За 24 ч', leaderLabel: 'Лидер суток', sparkSuffix: 'за 24 часа' },
  { id: '7d', label: '7 дней', column: 'За 7 д', leaderLabel: 'Лидер недели', sparkSuffix: 'за 7 дней' },
]

function resolveSeriesForTimeframe(
  instrument: MarketInstrument,
  timeframe: MarketTimeframe,
  isDemo: boolean,
  seriesByTimeframe: Record<MarketTimeframe, Record<string, number[]>>,
): number[] {
  if (isDemo) {
    if (timeframe === '24h') return instrument.series
    const range = timeframe === 'realtime' ? '1h' : timeframe
    const generated = makeSeries(instrument as unknown as Meme, range)
    return timeframe === 'realtime' ? generated.slice(-12) : generated
  }
  if (timeframe === '24h') return instrument.series
  return seriesByTimeframe[timeframe][instrument.ticker.toUpperCase()] ?? []
}

function resolveChangeForTimeframe(
  instrument: MarketInstrument,
  timeframe: MarketTimeframe,
  series: number[],
): number {
  if (timeframe === '24h') return instrument.change24h
  if (series.length >= 2 && series[0] > 0) {
    return Number(((series[series.length - 1] / series[0] - 1) * 100).toFixed(1))
  }
  return instrument.change24h
}

function parsePage(raw: string | null): number {
  const value = Number(raw)
  return Number.isInteger(value) && value >= 1 ? value : 1
}

function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  )
}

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
  const {
    status, error, isLive, isDemo, isStale, seriesLoading, seriesByTimeframe, instruments, holdings, retryMarket, requestSeries,
  } = useExchange()
  const [searchParams, setSearchParams] = useSearchParams()
  const [query, setQuery] = useState('')
  const [mode, setMode] = useState<'all' | 'up' | 'down'>('all')
  const [availability, setAvailability] = useState<'all' | 'buy' | 'sell'>('all')
  const [pageSize, setPageSize] = useState<number>(DEFAULT_PAGE_SIZE)
  const [timeframe, setTimeframe] = useState<MarketTimeframe>('24h')
  const quotesRef = useRef<HTMLElement | null>(null)

  const loading = status === 'loading'
  const failed = status === 'error'
  const tfMeta = TIMEFRAMES.find((t) => t.id === timeframe) ?? TIMEFRAMES[2]

  const enrichedInstruments = useMemo(
    () =>
      instruments.map((m) => {
        const tfSeries = resolveSeriesForTimeframe(m, timeframe, isDemo, seriesByTimeframe)
        const tfChange = resolveChangeForTimeframe(m, timeframe, tfSeries)
        return { ...m, tfSeries, tfChange }
      }),
    [instruments, timeframe, isDemo, seriesByTimeframe],
  )

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase()
    return enrichedInstruments.filter((m) => {
      if (q && !m.name.toLowerCase().includes(q) && !m.ticker.toLowerCase().includes(q)) return false
      if (mode !== 'all' && !(mode === 'up' ? m.tfChange > 0 : m.tfChange < 0)) return false
      if (availability === 'buy') return m.status === 'TRADING'
      if (availability === 'sell') {
        const holding = holdings[m.ticker.toUpperCase()]
        const availableQty = holding ? Math.max(0, holding.qty - holding.reservedQty) : 0
        return m.status === 'TRADING' && availableQty > 0
      }
      return true
    })
  }, [enrichedInstruments, query, mode, availability, holdings])

  const pageCount = Math.max(1, Math.ceil(rows.length / pageSize))
  const requestedPage = parsePage(searchParams.get('page'))
  // Пока данные грузятся или фильтр ничего не нашёл, страницу из URL не сбрасываем.
  const currentPage = rows.length > 0 ? Math.min(requestedPage, pageCount) : requestedPage
  const pageRows = useMemo(
    () => rows.slice((currentPage - 1) * pageSize, currentPage * pageSize),
    [rows, currentPage, pageSize],
  )
  const firstRow = rows.length === 0 ? 0 : (currentPage - 1) * pageSize + 1
  const lastRow = Math.min(currentPage * pageSize, rows.length)

  const applyPage = (next: number) => {
    const params = new URLSearchParams(searchParams)
    const target = Math.min(Math.max(1, next), pageCount)
    if (target <= 1) params.delete('page')
    else params.set('page', String(target))
    setSearchParams(params, { replace: true })
  }

  const resetPage = () => {
    if (searchParams.has('page')) applyPage(1)
  }

  const changePage = (next: number) => {
    const target = Math.min(Math.max(1, next), pageCount)
    if (target === currentPage) return
    applyPage(target)
    quotesRef.current?.scrollIntoView?.({
      behavior: prefersReducedMotion() ? 'auto' : 'smooth',
      block: 'start',
    })
  }

  // Если после обновления данных страница из URL стала больше последней — подрезаем её.
  useEffect(() => {
    if (rows.length === 0 || requestedPage === currentPage) return
    const params = new URLSearchParams(searchParams)
    if (currentPage <= 1) params.delete('page')
    else params.set('page', String(currentPage))
    setSearchParams(params, { replace: true })
  }, [rows.length, requestedPage, currentPage, searchParams, setSearchParams])

  const pageTickers = pageRows.map((m) => m.ticker).join(',')
  const pageRowsRef = useRef(pageRows)
  pageRowsRef.current = pageRows
  useEffect(() => {
    if (status !== 'live' || pageRows.length === 0) return
    void requestSeries(pageRows, timeframe)
    // pageRows меняет ссылку на каждом тике котировок, поэтому зависимость — по составу тикеров и периоду.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [status, pageTickers, timeframe, requestSeries])

  useEffect(() => {
    if (status !== 'live') return
    const timer = window.setInterval(() => {
      if (typeof document !== 'undefined' && document.visibilityState !== 'visible') return
      if (pageRowsRef.current.length === 0) return
      void requestSeries(pageRowsRef.current, timeframe, { force: true })
    }, 15_000)
    return () => window.clearInterval(timer)
  }, [status, timeframe, requestSeries])

  const leader = useMemo(() => {
    if (enrichedInstruments.length === 0) return null
    return [...enrichedInstruments].sort((a, b) => b.tfChange - a.tfChange)[0]
  }, [enrichedInstruments])

  const memeOfDay = leader ?? instruments[0]
  const showTable = !loading && !(failed && instruments.length === 0)
  const modeLabel = isDemo ? 'Демо-котировки' : isLive ? 'Биржевые котировки' : 'Данные недоступны'
  const rowsLabel =
    rows.length === 0
      ? `0 ${plural(0, ['мем', 'мема', 'мемов'])}`
      : `Показано ${firstRow}–${lastRow} из ${rows.length} ${plural(rows.length, ['мем', 'мема', 'мемов'])}`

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
            <section className="card quotes-card" aria-labelledby="quotes-title" ref={quotesRef}>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
                <div>
                  <CardLabel>01 / Котировки</CardLabel>
                  <h2 id="quotes-title" className="section-title card-heading">Все мемы</h2>
                </div>
                {isLive && (
                  <span className="live-pill" aria-label="Данные обновляются в реальном времени">
                    <span className="live-pill__dot" aria-hidden="true" />
                    LIVE
                  </span>
                )}
              </div>
              <div className="filters">
                <label className="filter filter--search">
                  <SearchIcon width={12} height={12} /><span className="sr-only">Поиск мема</span>
                  <input
                    type="search"
                    placeholder="Поиск мема"
                    value={query}
                    onChange={(e) => { setQuery(e.target.value); resetPage() }}
                  />
                </label>
                <label className="filter"><span className="sr-only">Фильтр по динамике</span>
                  <select value={mode} onChange={(e) => { setMode(e.target.value as typeof mode); resetPage() }}>
                    <option value="all">Все мемы</option><option value="up">Растут</option><option value="down">Снижаются</option>
                  </select>
                </label>
                <label className="filter"><span className="sr-only">Фильтр по доступности</span>
                  <select
                    value={availability}
                    aria-label="Доступность для торговли"
                    onChange={(e) => { setAvailability(e.target.value as typeof availability); resetPage() }}
                  >
                    <option value="all">Все сделки</option>
                    <option value="buy">Доступно к покупке</option>
                    <option value="sell">Доступно к продаже</option>
                  </select>
                </label>
                <label className="filter"><span className="sr-only">Мемов на странице</span>
                  <select
                    value={pageSize}
                    aria-label="Мемов на странице"
                    onChange={(e) => { setPageSize(Number(e.target.value)); resetPage() }}
                  >
                    {PAGE_SIZES.map((size) => <option key={size} value={size}>По {size}</option>)}
                  </select>
                </label>
                <label className="filter"><span className="sr-only">Период отслеживания</span>
                  <select
                    value={timeframe}
                    aria-label="Период отслеживания"
                    onChange={(e) => { setTimeframe(e.target.value as MarketTimeframe); resetPage() }}
                  >
                    {TIMEFRAMES.map((tf) => <option key={tf.id} value={tf.id}>{tf.label}</option>)}
                  </select>
                </label>
              </div>

              {loading ? (
                <MarketSkeleton />
              ) : showTable ? (
                <>
                  <div className="table-scroll">
                    <table className="data-table market-table" aria-busy={seriesLoading || undefined}>
                      <caption className="sr-only">Котировки мемов</caption>
                      <thead><tr><th scope="col">Мем</th><th scope="col">Цена</th><th scope="col">{tfMeta.column}</th><th scope="col" colSpan={2}>Сигнал</th><th scope="col" className="col-right">Уведомл.</th></tr></thead>
                      <tbody>
                        {pageRows.map((m) => {
                          const dir = changeDirection(m.tfChange)
                          return (
                            <tr key={m.id}>
                              <td><Link to={`/exchange/meme/${m.id}`} className="row-link"><MemeCell meme={m} withTicker={false} /><span className="sr-only">{m.name} / {m.ticker}</span></Link></td>
                              <td className="price">{formatPrice(m.price)}</td>
                              <td className={`change change--${dir}`}>{formatChange(m.tfChange)}</td>
                              <td className="signal"><span className={`change change--${dir}`}>{dir === 'down' ? <ArrowDown width={11} height={11} /> : <ArrowUp width={11} height={11} />}{dir === 'down' ? 'Снижение' : 'Рост'}</span></td>
                              <td className="col-spark">
                                <Sparkline values={m.tfSeries} direction={dir} label={`Динамика ${m.ticker} ${tfMeta.sparkSuffix}`} />
                              </td>
                              <td className="col-right"><TickerAlertButton ticker={m.ticker} compact /></td>
                            </tr>
                          )
                        })}
                        {rows.length === 0 && <tr><td colSpan={6} className="empty">Ничего не найдено. Попробуйте другой запрос.</td></tr>}
                      </tbody>
                    </table>
                  </div>
                  <Pagination page={currentPage} pageCount={pageCount} onPageChange={changePage} label="Страницы котировок" />
                </>
              ) : (
                <MarketError message={error} onRetry={() => void retryMarket()} />
              )}

              <p className="table-note mono" aria-live="polite">
                {loading ? 'Загружаем данные…' : failed && instruments.length === 0 ? 'Данные недоступны' : `${rowsLabel} · ${modeLabel}`}
              </p>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Мемов на рынке', value: loading ? '—' : String(instruments.length), lime: true },
              { label: tfMeta.leaderLabel, value: loading || !leader ? '—' : `${leader.ticker} ${formatChange(leader.tfChange)}` },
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
            <p className="aside-text">Цена и изменение отражают последние сделки, а до первой сделки — индикативную цену маркет-мейкера по текущему хайпу. Спарклайн обновляется в реальном времени.</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}