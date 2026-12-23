import { useMemo, useState } from 'react'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { Listbox } from '@/components/ui/Listbox'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { useToast } from '@/store/ToastContext'
import { formatPrice, plural } from '@/utils/format'
import { orderStatusLabel, orderStatusReasonLabel } from '@/utils/orders'

type StatusFilter = 'all' | 'active' | 'filled' | 'cancelled' | 'rejected'

function formatOrderDate(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return '—'
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}.${String(d.getFullYear()).slice(2)} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

export default function OrdersPage() {
  const { isAuthenticated } = useAuth()
  const { push: toast } = useToast()
  const {
    status, error, isLive, isDemo, isStale, accountError, accountLoading,
    instruments, orders, reservedCashAmount, holdings, cancel, refreshAccount, refreshMarket,
  } = useExchange()

  const [asset, setAsset] = useState('all')
  const [side, setSide] = useState('all')
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('all')
  const [cancelingId, setCancelingId] = useState<string | null>(null)
  const [cancelError, setCancelError] = useState<string | null>(null)

  const handleCancel = async (orderId: string) => {
    setCancelError(null)
    setCancelingId(orderId)
    try {
      await cancel(orderId)
      toast('Заявка отменена', { tone: 'success' })
    } catch (err: unknown) {
      const message = err instanceof Error ? err.message : 'Не удалось отменить заявку.'
      setCancelError(message)
      toast(message, { tone: 'error' })
    } finally {
      setCancelingId(null)
    }
  }

  const rows = useMemo(
    () =>
      orders.filter((o) => {
        const assetOk = asset === 'all' || o.ticker.toLowerCase() === asset.toLowerCase()
        const sideOk = side === 'all' || o.side === side
        const statusOk =
          statusFilter === 'all' ||
          (statusFilter === 'active' && (o.status === 'OPEN' || o.status === 'PARTIALLY_FILLED')) ||
          (statusFilter === 'filled' && o.status === 'FILLED') ||
          (statusFilter === 'cancelled' && o.status === 'CANCELLED') ||
          (statusFilter === 'rejected' && o.status === 'REJECTED')
        return assetOk && sideOk && statusOk
      }),
    [orders, asset, side, statusFilter],
  )

  const active = orders.filter((o) => o.status === 'OPEN' || o.status === 'PARTIALLY_FILLED')
  const buys = orders.filter((o) => o.side === 'buy')
  const units = instruments
    .map((m) => ({ m, n: holdings[m.ticker.toUpperCase()]?.reservedQty ?? 0 }))
    .filter((x) => x.n > 0)
  const unitsText = units.length ? units.map((x) => `${x.n} ${x.m.ticker}`).join(', ') : '—'
  const loading = status === 'loading' || (accountLoading && orders.length === 0 && isLive && isAuthenticated)

  return (
    <ExchangeShell label="05 / Биржа" title="Заявки" lead="Все ваши заявки: активные, исполненные и отменённые.">
      {isDemo && (
        <div className="notice notice--demo" role="status">
          <strong>Демо-режим.</strong> Заявки и резервы учебные; они не отправляются на биржу.
        </div>
      )}
      {isStale && (
        <div className="notice notice--warn" role="status">
          Не удалось обновить данные: {error ?? 'неизвестная ошибка'}. Показаны последние успешные заявки.
        </div>
      )}
      {accountError && (
        <div className="notice notice--warn" role="status">
          Не удалось обновить счёт: {accountError}
          <button type="button" className="btn btn--sm" onClick={() => void refreshAccount()}>Повторить</button>
        </div>
      )}
      {status === 'error' && (
        <div className="notice notice--warn" role="status">
          Биржа временно недоступна: {error ?? 'неизвестная ошибка'}
          <button type="button" className="btn btn--sm" onClick={() => void refreshMarket()}>Повторить</button>
        </div>
      )}
      {isLive && !isAuthenticated && (
        <div className="social-status-banner">
          <span>Войдите в аккаунт, чтобы управлять своими заявками. </span>
          <ButtonLink to="/login" size="sm" variant="primary">Войти</ButtonLink>
        </div>
      )}

      <div className="exchange-grid exchange-grid--orders">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="queue-title">
              <CardLabel>01 / Очередь</CardLabel>
              <h2 id="queue-title" className="section-title card-heading">Все заявки</h2>
              <div className="filters">
                <div className="filter">
                  <Listbox
                    ariaLabel="Актив"
                    value={asset}
                    onChange={setAsset}
                    options={[
                      { value: 'all', label: 'Все активы' },
                      ...instruments.map((m) => ({ value: m.ticker, label: m.ticker })),
                    ]}
                  />
                </div>
                <div className="filter">
                  <Listbox
                    ariaLabel="Сторона"
                    value={side}
                    onChange={setSide}
                    options={[
                      { value: 'all', label: 'Все стороны' },
                      { value: 'buy', label: 'Покупка' },
                      { value: 'sell', label: 'Продажа' },
                    ]}
                  />
                </div>
                <div className="filter">
                  <Listbox
                    ariaLabel="Статус"
                    value={statusFilter}
                    onChange={(value) => setStatusFilter(value as StatusFilter)}
                    options={[
                      { value: 'all', label: 'Все статусы' },
                      { value: 'active', label: 'Активные' },
                      { value: 'filled', label: 'Исполненные' },
                      { value: 'cancelled', label: 'Отменённые' },
                      { value: 'rejected', label: 'Отклонённые' },
                    ]}
                  />
                </div>
              </div>
              {cancelError && (
                <div className="form-msg form-msg--err mb-12" role="alert">
                  {cancelError}
                </div>
              )}
              {loading ? (
                <div className="table-scroll">
                  <table className="data-table" aria-busy="true">
                    <caption className="sr-only">Загрузка заявок</caption>
                    <thead><tr><th scope="col">Актив</th><th scope="col">Сторона</th><th scope="col">Тип</th><th scope="col">Цена</th><th scope="col">Кол-во / исполнено</th><th scope="col">Статус</th><th scope="col">Причина</th><th scope="col">Дата</th><th scope="col" /></tr></thead>
                    <tbody>
                      {Array.from({ length: 4 }).map((_, row) => (
                        <tr key={row}>
                          {Array.from({ length: 8 }).map((_, cell) => <td key={cell}><span className="skeleton" /></td>)}
                          <td><span className="skeleton" /></td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              ) : (
                <div className="table-scroll">
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th scope="col">Актив</th>
                        <th scope="col">Сторона</th>
                        <th scope="col">Тип</th>
                        <th scope="col">Цена / ставка</th>
                        <th scope="col">Кол-во / исполнено</th>
                        <th scope="col">Статус</th>
                        <th scope="col">Причина</th>
                        <th scope="col">Дата</th>
                        <th scope="col" className="col-right">Действие</th>
                      </tr>
                    </thead>
                    <tbody>
                      {rows.map((o) => {
                        const canCancel = o.status === 'OPEN' || o.status === 'PARTIALLY_FILLED'
                        const reason = orderStatusReasonLabel(o.statusReason)
                        const statusLabel = orderStatusLabel(o.status)
                        return (
                          <tr key={o.id} className="row-in">
                            <td className="strong">{o.ticker}</td>
                            <td>{o.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                            <td>{o.type === 'market' ? 'Рыночная' : 'Лимитная'}</td>
                            <td className="price">
                              {o.type === 'market' ? 'по рынку' : formatPrice(o.price)}
                              {o.type === 'market' && o.status === 'FILLED' && <span className="cell-muted"> · {formatPrice(o.price)}</span>}
                            </td>
                            <td className="col-num">{o.filledQty > 0 ? `${o.filledQty} / ${o.qty}` : o.qty}</td>
                            <td>{statusLabel}</td>
                            <td className="order-reason">
                              {reason ?? (o.status === 'REJECTED' || o.status === 'CANCELLED' ? 'Причина не указана' : '—')}
                            </td>
                            <td className="col-num">{formatOrderDate(o.createdAt)}</td>
                            <td className="col-right">
                              {canCancel ? (
                                <button
                                  type="button"
                                  className="btn btn--sm btn--pink"
                                  disabled={cancelingId === o.id}
                                  onClick={() => void handleCancel(o.id)}
                                  aria-label={`Отменить заявку: ${o.ticker}, ${o.qty} шт., ${statusLabel}`}
                                >
                                  {cancelingId === o.id ? 'Отмена…' : 'Отменить'}
                                </button>
                              ) : (
                                <span className="cell-muted">—</span>
                              )}
                            </td>
                          </tr>
                        )
                      })}
                      {rows.length === 0 && (
                        <tr><td colSpan={9} className="empty">
                          {orders.length === 0 ? 'У вас пока нет заявок.' : 'Нет заявок по выбранным фильтрам.'}
                        </td></tr>
                      )}
                    </tbody>
                  </table>
                </div>
              )}
              <p className="table-note">
                {loading ? 'Загружаем заявки…' : `${rows.length} ${plural(rows.length, ['заявка', 'заявки', 'заявок'])} · ${isDemo ? 'демо' : isLive ? 'биржа' : 'нет данных'}`}
              </p>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Все заявки', value: `${orders.length} ${plural(orders.length, ['заявка', 'заявки', 'заявок'])}`, lime: true },
              { label: 'Активные', value: String(active.length) },
              { label: 'Резерв в М', value: formatPrice(reservedCashAmount) },
              { label: 'Резерв в мемах', value: unitsText },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="Сводка" title="Зарезервировано" delay={60}>
            <p className="aside-big">{formatPrice(reservedCashAmount)}</p>
            <p className="aside-text">
              Заявок на покупку: {buys.length} {plural(buys.length, ['заявке', 'заявках', 'заявках'])}. {units.length ? `В продаже отдельно зарезервировано ${unitsText}.` : 'Мемы под продажу не зарезервированы.'}
            </p>
            <div className="aside-action"><ButtonLink to="/exchange/trade" variant="primary" icon="arrow-up-right">Новая заявка</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title="Статус заявок" delay={140}>
            <p className="aside-text">
              Лимитная заявка ждёт подходящей цены. Исполненные и отменённые заявки остаются здесь для истории; после отмены резерв освобождается.
            </p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}