import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { ButtonLink } from '@/components/ui/Button'
import { CardLabel, MemeCell, StatTiles, type Tile } from '@/components/exchange/parts'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'

const ORDER_STATUS_LABEL: Record<string, string> = {
  OPEN: 'Открыта',
  PARTIALLY_FILLED: 'Частично исполнена',
  FILLED: 'Исполнена',
  CANCELLED: 'Отменена',
  REJECTED: 'Отклонена',
}

function WalletSkeleton() {
  return (
    <div className="stack" aria-busy="true" role="status">
      <div className="tiles">
        {Array.from({ length: 3 }).map((_, i) => <div className="stat-tile" key={i}><span className="skeleton" /></div>)}
      </div>
      <div className="card">
        <span className="skeleton" />
        <div className="skeleton-row">
          <span className="skeleton" />
          <span className="skeleton" />
          <span className="skeleton" />
        </div>
      </div>
    </div>
  )
}

export default function WalletPage() {
  const { isAuthenticated } = useAuth()
  const {
    status, error, isLive, isDemo, isStale, accountError,
    instruments, cash, reservedCashAmount, holdings, orders, trades,
    refreshAccount, refreshMarket,
  } = useExchange()

  const loading = status === 'loading'
  const marketMissing = status === 'error' && instruments.length === 0

  const positions = instruments.filter((inst) => {
    const holding = holdings[inst.ticker.toUpperCase()]
    return !!holding && (holding.qty > 0 || holding.reservedQty > 0)
  })
  const assetValue = positions.reduce((sum, inst) => {
    const holding = holdings[inst.ticker.toUpperCase()]
    return sum + (holding?.qty ?? 0) * inst.price
  }, 0)
  const activeOrders = orders.filter((o) => o.status === 'OPEN' || o.status === 'PARTIALLY_FILLED').slice(0, 5)
  const recentTrades = trades.slice(0, 5)

  const summaryTiles: Tile[] = [
    { label: 'Свободные средства', value: formatPrice(cash), lime: true },
    { label: 'Резерв под заявки', value: formatPrice(reservedCashAmount) },
    { label: 'Оценка мемов', value: formatPrice(assetValue) },
  ]

  return (
    <>
      <PageHero
        label="07 / Биржа"
        title="Кошелёк"
        lead="Виртуальный баланс, позиции и последние операции."
        tone="pink"
        aside={<ButtonLink to="/exchange" variant="secondary" size="sm">На биржу</ButtonLink>}
      />
      <Ticker compact />
      <div className="container wallet-page">
        {isDemo && (
          <div className="notice notice--demo" role="status">
            <strong>Демо-режим.</strong> Баланс, позиции и операции учебные; они не связаны с реальной биржей.
          </div>
        )}
        {isStale && (
          <div className="notice notice--warn" role="status">
            Не удалось обновить котировки: {error ?? 'неизвестная ошибка'}. Показаны последние успешные данные.
          </div>
        )}
        {accountError && (
          <div className="notice notice--warn" role="status">
            Не удалось обновить счёт: {accountError}
            <button type="button" className="btn btn--sm" onClick={() => void refreshAccount()}>Повторить</button>
          </div>
        )}

        {loading ? (
          <WalletSkeleton />
        ) : marketMissing ? (
          <div className="card">
            <CardLabel>00 / Данные</CardLabel>
            <h2 className="section-title card-heading">Биржу не удалось загрузить</h2>
            <p className="empty-state__text wallet-empty__text">{error ?? 'Проверьте соединение и повторите попытку.'}</p>
            <div className="aside-action">
              <button type="button" className="btn btn--primary" onClick={() => void refreshMarket()}>Повторить</button>
            </div>
          </div>
        ) : isLive && !isAuthenticated ? (
          <div className="card">
            <CardLabel>00 / Вход</CardLabel>
            <h2 className="section-title card-heading">Нужен вход</h2>
            <p className="empty-state__text wallet-empty__text">
              Кошелёк показывает ваш баланс и позиции. Войдите, чтобы увидеть свои данные.
            </p>
            <div className="aside-action">
              <ButtonLink to="/login" variant="primary" icon="arrow">Войти</ButtonLink>
            </div>
          </div>
        ) : (
          <>
            <div className="wallet-grid">
              <div className="stack">
                <StatTiles tiles={summaryTiles} />
                <section className="card" aria-labelledby="positions-title">
                  <div className="section-head">
                    <div>
                      <CardLabel>01 / Позиции</CardLabel>
                      <h2 id="positions-title" className="section-title card-heading">Мемы в портфеле</h2>
                    </div>
                    <ButtonLink to="/exchange/trade" variant="secondary" size="sm" icon="arrow">Торговать</ButtonLink>
                  </div>
                  {positions.length === 0 ? (
                    <div className="empty-state">
                      <p className="empty-state__title">Пока нет мемов</p>
                      <p className="empty-state__text">Покупка первого мема откроет позицию здесь.</p>
                      <ButtonLink to="/exchange/trade" variant="primary" size="sm" icon="arrow">Перейти к торговле</ButtonLink>
                    </div>
                  ) : (
                    <div className="table-scroll">
                      <table className="data-table">
                        <caption className="sr-only">Ваши позиции в мемах</caption>
                      <thead>
                        <tr><th scope="col">Мем</th><th scope="col">Кол-во</th><th scope="col">Средняя цена</th><th scope="col">Стоимость</th><th scope="col">За 24 ч</th></tr>
                      </thead>
                      <tbody>
                        {positions.map((inst) => {
                          const holding = holdings[inst.ticker.toUpperCase()]
                          const dir = changeDirection(inst.change24h)
                          const value = (holding?.qty ?? 0) * inst.price
                          return (
                            <tr key={inst.id}>
                              <td><MemeCell meme={inst} /></td>
                              <td className="col-num">
                                {holding?.qty ?? 0}
                                {holding && holding.reservedQty > 0 && <span className="cell-muted"> (+{holding.reservedQty} в резерве)</span>}
                              </td>
                              <td className="col-num">{formatPrice(holding?.avgPrice ?? inst.price)}</td>
                              <td className="price">{formatPrice(value)}</td>
                              <td><span className={`change change--${dir}`}>{formatChange(inst.change24h)}</span></td>
                            </tr>
                          )
                        })}
                        </tbody>
                      </table>
                    </div>
                  )}
                  <p className="table-note">Резерв — единицы мемов, заблокированные под открытые заявки. Деньги виртуальные.</p>
                </section>
              </div>

              <div className="stack">
                <section className="card" aria-labelledby="trades-title">
                  <div className="section-head">
                    <div>
                      <CardLabel>02 / Операции</CardLabel>
                      <h2 id="trades-title" className="section-title card-heading">Последние сделки</h2>
                    </div>
                    <ButtonLink to="/exchange/history" variant="secondary" size="sm">Все сделки</ButtonLink>
                  </div>
                  {recentTrades.length === 0 ? (
                    <p className="empty">Сделок пока нет.</p>
                  ) : (
                    <div className="table-scroll">
                      <table className="data-table">
                        <caption className="sr-only">Последние сделки</caption>
                      <thead><tr><th scope="col">Дата</th><th scope="col">Мем</th><th scope="col">Сторона</th><th scope="col">Объём</th><th scope="col">На сумму</th></tr></thead>
                      <tbody>
                        {recentTrades.map((t) => (
                          <tr key={t.id}>
                            <td className="col-num">{t.date}</td>
                            <td className="strong">{t.ticker}</td>
                            <td>{t.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                            <td className="col-num">{t.qty}</td>
                            <td className="price">{formatPrice(t.total)}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                    </div>
                  )}
                </section>

                <section className="card" aria-labelledby="orders-title">
                  <div className="section-head">
                    <div>
                      <CardLabel>03 / Заявки</CardLabel>
                      <h2 id="orders-title" className="section-title card-heading">Активные заявки</h2>
                    </div>
                    <ButtonLink to="/exchange/orders" variant="secondary" size="sm">Все заявки</ButtonLink>
                  </div>
                  {activeOrders.length === 0 ? (
                    <p className="empty">Активных заявок нет.</p>
                  ) : (
                    <div className="table-scroll">
                      <table className="data-table">
                        <caption className="sr-only">Активные заявки</caption>
                      <thead><tr><th scope="col">Мем</th><th scope="col">Сторона</th><th scope="col">Тип</th><th scope="col">Кол-во</th><th scope="col">Статус</th></tr></thead>
                      <tbody>
                        {activeOrders.map((o) => (
                          <tr key={o.id}>
                            <td className="strong">{o.ticker}</td>
                            <td>{o.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                            <td>{o.type === 'market' ? 'Рыночная' : 'Лимитная'}</td>
                            <td className="col-num">{o.filledQty > 0 ? `${o.qty} (исполнено ${o.filledQty})` : o.qty}</td>
                            <td>{ORDER_STATUS_LABEL[o.status] ?? o.status}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                    </div>
                  )}
                </section>
              </div>
            </div>
            <p className="table-note mono">
              {isLive ? 'Данные биржи' : 'Демо-данные'} · виртуальная валюта М
            </p>
          </>
        )}
      </div>
    </>
  )
}