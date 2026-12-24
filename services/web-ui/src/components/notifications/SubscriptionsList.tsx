import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  isMarketPriceType,
  isPriceThresholdType,
  isTradePriceType,
  MAX_ACTIVE_SUBSCRIPTIONS,
  SUBSCRIPTION_SOURCE_BADGE,
  SUBSCRIPTION_TYPE_LABELS,
  type SubscriptionResponse,
  type SubscriptionType,
} from '@/api/notifications'
import { StatTiles } from '@/components/exchange/parts'
import { RefreshIcon, SearchIcon, TrashIcon } from '@/components/ui/icons'
import { Listbox } from '@/components/ui/Listbox'
import { useExchange, type MarketInstrument } from '@/store/ExchangeContext'
import { useNotifications } from '@/store/NotificationsContext'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'

interface SubscriptionsListProps {
  onCreateClick?: () => void
}

function renderCondition(sub: SubscriptionResponse, inst?: MarketInstrument): { main: string; hint?: string } {
  if (isPriceThresholdType(sub.type) && sub.thresholdMinor != null) {
    const threshold = sub.thresholdMinor / 100
    const isAbove = sub.type === 'PRICE_ABOVE' || sub.type === 'MARKET_PRICE_ABOVE'
    const sign = isAbove ? '≥' : '≤'
    let hint: string | undefined

    if (isMarketPriceType(sub.type)) {
      const refPrice = inst?.fairPrice ?? inst?.price
      if (refPrice !== undefined && refPrice > 0) {
        const diffPct = ((threshold - refPrice) / refPrice) * 100
        const reached = isAbove ? refPrice >= threshold : refPrice <= threshold
        hint = reached
          ? 'Порог достигнут (рынок)'
          : `${diffPct > 0 ? '+' : ''}${diffPct.toFixed(1)}% от рыночной`
      }
    } else if (isTradePriceType(sub.type)) {
      if (inst && inst.hasTrades === false) {
        hint = 'Ожидает реальных сделок'
      } else {
        const refPrice = inst?.lastTradedPrice ?? inst?.price
        if (refPrice !== undefined && refPrice > 0) {
          const diffPct = ((threshold - refPrice) / refPrice) * 100
          const reached = isAbove ? refPrice >= threshold : refPrice <= threshold
          hint = reached
            ? 'Порог достигнут (сделка)'
            : `${diffPct > 0 ? '+' : ''}${diffPct.toFixed(1)}% от посл. сделки`
        }
      }
    }
    return { main: `${sign} ${formatPrice(threshold)}`, hint }
  }
  if (sub.type === 'MY_TRADES') {
    return { main: sub.ticker ? `Сделки по ${sub.ticker}` : 'Все мои сделки' }
  }
  if (sub.type === 'NEWS') {
    return { main: sub.ticker ? `Новости по ${sub.ticker}` : 'Все новости рынка' }
  }
  return { main: 'Ежедневно в 19:00' }
}

export function SubscriptionsList({ onCreateClick }: SubscriptionsListProps) {
  const { getInstrument } = useExchange()
  const { subscriptions, telegramStatus, loading, error, refresh, unsubscribe } = useNotifications()

  const [query, setQuery] = useState('')
  const [typeFilter, setTypeFilter] = useState<'ALL' | SubscriptionType>('ALL')
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all')
  const [deletingId, setDeletingId] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const activeCount = useMemo(() => subscriptions.filter((s) => s.active).length, [subscriptions])
  const uniqueTickers = useMemo(
    () => new Set(subscriptions.map((s) => s.ticker).filter(Boolean)).size,
    [subscriptions],
  )

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    return subscriptions.filter((s) => {
      if (typeFilter !== 'ALL' && s.type !== typeFilter) return false
      if (statusFilter === 'active' && !s.active) return false
      if (statusFilter === 'inactive' && s.active) return false
      if (q) {
        const inst = s.ticker ? getInstrument(s.ticker) : undefined
        const matchTicker = (s.ticker ?? '').toLowerCase().includes(q)
        const matchName = (inst?.name ?? '').toLowerCase().includes(q)
        const matchType = SUBSCRIPTION_TYPE_LABELS[s.type].toLowerCase().includes(q)
        if (!matchTicker && !matchName && !matchType) return false
      }
      return true
    })
  }, [subscriptions, typeFilter, statusFilter, query, getInstrument])

  async function handleDelete(id: string) {
    setDeletingId(id)
    setActionError(null)
    try {
      await unsubscribe(id)
    } catch (err: unknown) {
      setActionError(err instanceof Error ? err.message : 'Не удалось удалить подписку.')
    } finally {
      setDeletingId(null)
    }
  }

  return (
    <div className="stack">
      <StatTiles
        tiles={[
          { label: 'Всего подписок', value: String(subscriptions.length), lime: true },
          { label: 'Активных', value: `${activeCount} / ${MAX_ACTIVE_SUBSCRIPTIONS}` },
          { label: 'Тикеров', value: String(uniqueTickers) },
          { label: 'Telegram', value: telegramStatus?.linked ? 'Привязан' : 'Не привязан' },
        ]}
      />

      <section className="card" aria-labelledby="subs-table-title">
        <div className="section-head" style={{ marginBottom: 14 }}>
          <div>
            <p className="eyebrow">01 / Мониторинг</p>
            <h2 id="subs-table-title" className="section-title" style={{ marginTop: 6 }}>
              Мои подписки и статусы тикеров
            </h2>
          </div>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
            <button type="button" className="btn btn--sm" onClick={() => refresh()} disabled={loading}>
              <RefreshIcon className="btn__icon" />
              {loading ? 'Обновляем…' : 'Обновить'}
            </button>
            {onCreateClick && (
              <button type="button" className="btn btn--primary btn--sm" onClick={onCreateClick}>
                + Новая подписка
              </button>
            )}
          </div>
        </div>

        <div className="filters">
          <label className="filter filter--search">
            <SearchIcon width={12} height={12} />
            <span className="sr-only">Поиск по тикеру</span>
            <input
              type="search"
              placeholder="Поиск по тикеру или типу"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
          </label>

          <div className="filter">
            <Listbox
              ariaLabel="Фильтр по типу"
              value={typeFilter}
              onChange={(value) => setTypeFilter(value as typeof typeFilter)}
              options={[
                { value: 'ALL', label: 'Все типы' },
                ...(Object.keys(SUBSCRIPTION_TYPE_LABELS) as SubscriptionType[]).map((t) => ({
                  value: t,
                  label: SUBSCRIPTION_TYPE_LABELS[t],
                })),
              ]}
            />
          </div>

          <div className="filter">
            <Listbox
              ariaLabel="Фильтр по активности"
              value={statusFilter}
              onChange={(value) => setStatusFilter(value as typeof statusFilter)}
              options={[
                { value: 'all', label: 'Все статусы' },
                { value: 'active', label: 'Только активные' },
                { value: 'inactive', label: 'Неактивные' },
              ]}
            />
          </div>
        </div>

        {(error || actionError) && (
          <div className="form__error" role="alert" style={{ marginBottom: 14 }}>
            {actionError || error}
          </div>
        )}

        <div className="table-scroll">
        <table className="data-table">
          <thead>
            <tr>
              <th scope="col">Тикер / Статус рынка</th>
              <th scope="col">Тип</th>
              <th scope="col">Условие</th>
              <th scope="col">Подписка</th>
              <th scope="col" className="col-right">Действие</th>
            </tr>
          </thead>
          <tbody>
            {filtered.map((sub) => {
              const inst = sub.ticker ? getInstrument(sub.ticker) : undefined
              const cond = renderCondition(sub, inst)
              const dir = inst ? changeDirection(inst.change24h) : 'flat'
              const sourceBadge = SUBSCRIPTION_SOURCE_BADGE[sub.type]

              return (
                <tr key={sub.id}>
                  <td>
                    {sub.ticker ? (
                      <div style={{ display: 'grid', gap: 4 }}>
                        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
                          {inst ? (
                            <Link to={`/exchange/meme/${inst.id}`} className="text-link mono">
                              {sub.ticker}
                            </Link>
                          ) : (
                            <span className="mono" style={{ fontWeight: 700 }}>{sub.ticker}</span>
                          )}
                          {inst ? (
                            <span className={`status-pill ${inst.status === 'TRADING' ? 'status-pill--ok' : 'status-pill--danger'}`}>
                              {inst.status === 'TRADING' ? 'Торгуется' : 'Делистинг'}
                            </span>
                          ) : (
                            <span className="status-pill status-pill--muted">Нет на бирже</span>
                          )}
                        </div>
                        {inst ? (
                          <span className="mono" style={{ fontSize: '0.78rem', color: 'var(--color-muted)' }}>
                            {inst.name} ·{' '}
                            {inst.hasTrades &&
                            inst.fairPrice !== undefined &&
                            inst.lastTradedPrice !== undefined &&
                            Math.abs(inst.fairPrice - inst.lastTradedPrice) >= 0.005
                              ? `Сделка: ${formatPrice(inst.lastTradedPrice)} · Рынок: ${formatPrice(inst.fairPrice)}`
                              : inst.hasTrades === false && inst.fairPrice !== undefined
                                ? `Рынок: ${formatPrice(inst.fairPrice)}`
                                : formatPrice(inst.price)}{' '}
                            <span className={`change change--${dir}`}>({formatChange(inst.change24h)})</span>
                          </span>
                        ) : (
                          <span style={{ fontSize: '0.78rem', color: 'var(--color-muted)' }}>
                            Ожидает листинга или вне списка рынка
                          </span>
                        )}
                      </div>
                    ) : (
                      <div style={{ display: 'grid', gap: 4 }}>
                        <strong>{sub.type === 'DAILY_DIGEST' ? 'Весь портфель и рынок' : 'Все тикеры'}</strong>
                        <span className="status-pill status-pill--muted">Глобальная</span>
                      </div>
                    )}
                  </td>
                  <td>
                    <div style={{ display: 'grid', gap: 4 }}>
                      <span>{SUBSCRIPTION_TYPE_LABELS[sub.type]}</span>
                      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
                        {sourceBadge && (
                          <span className={`status-pill ${sourceBadge === 'Рынок' ? 'status-pill--ok' : 'status-pill--muted'}`}>
                            {sourceBadge}
                          </span>
                        )}
                        {sub.oneShot && <span className="tag tag--lavender">Одноразовая</span>}
                      </div>
                    </div>
                  </td>
                  <td>
                    <div style={{ display: 'grid', gap: 2 }}>
                      <span className="mono" style={{ fontWeight: 600 }}>{cond.main}</span>
                      {cond.hint && (
                        <span className="mono" style={{ fontSize: '0.74rem', color: 'var(--color-muted)' }}>
                          {cond.hint}
                        </span>
                      )}
                    </div>
                  </td>
                  <td>
                    <span className={`status-pill ${sub.active ? 'status-pill--ok' : 'status-pill--muted'}`}>
                      {sub.active ? 'Активна' : 'Неактивна'}
                    </span>
                  </td>
                  <td className="col-right">
                    <button
                      type="button"
                      className="btn btn--sm"
                      disabled={deletingId === sub.id}
                      onClick={() => handleDelete(sub.id)}
                      aria-label={`Удалить подписку ${sub.ticker ?? sub.type}`}
                    >
                      <TrashIcon className="btn__icon" />
                      {deletingId === sub.id ? 'Удаляем…' : 'Удалить'}
                    </button>
                  </td>
                </tr>
              )
            })}
            {filtered.length === 0 && (
              <tr>
                <td colSpan={5} className="empty">
                  {loading
                    ? 'Загружаем подписки…'
                    : subscriptions.length === 0
                      ? 'У вас пока нет подписок на уведомления.'
                      : 'Ничего не найдено по текущим фильтрам.'}
                </td>
              </tr>
            )}
          </tbody>
        </table>
        </div>
      </section>
    </div>
  )
}
