import { useState } from 'react'
import { CardLabel, ExchangeShell, MemeCell, StatTiles } from '@/components/exchange/parts'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { Diamond } from '@/components/ui/icons'
import { Listbox } from '@/components/ui/Listbox'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatInt, formatPrice, plural } from '@/utils/format'

export default function PortfolioPage() {
  const { isAuthenticated } = useAuth()
  const { instruments, holdings, cash, isLive } = useExchange()
  const [asset, setAsset] = useState('all')

  const held = instruments.filter((m) => (holdings[m.ticker.toUpperCase()]?.qty ?? 0) > 0)
  const rows = held.filter((m) => asset === 'all' || m.id === asset)
  const totalValue = held.reduce(
    (sum, m) => sum + (holdings[m.ticker.toUpperCase()]?.qty ?? 0) * m.price,
    0,
  )
  const value = formatPrice(totalValue)
  const count = `${held.length} ${plural(held.length, ['мем', 'мема', 'мемов'])}`

  return (
    <ExchangeShell label="04 / Биржа" title="Мой портфель" lead="Смотрите, какие мемы у вас есть и как меняется их стоимость." tone="pink">
      {isLive && !isAuthenticated && (
        <div className="social-status-banner mb-16">
          <span>Войдите в аккаунт, чтобы увидеть свой реальный портфель. </span>
          <ButtonLink to="/login" size="sm" variant="primary">Войти</ButtonLink>
        </div>
      )}

      <div className="portfolio-top">
        <Reveal>
          <section className="card card--pink">
            <span className="tag tag--paper tag--mono"><Diamond width={9} height={9} />Сводка</span>
            <h2 className="info-title">Стоимость активов</h2>
            <p className="aside-big">{value}</p>
            <p className="aside-text">{count} · по текущим котировкам</p>
            <div className="aside-action"><ButtonLink to="/wallet" variant="primary" icon="arrow-up-right">К кошельку</ButtonLink></div>
          </section>
        </Reveal>
        <div className="stack">
          <Reveal delay={60}><StatTiles tiles={[
            { label: 'Оценка мемов', value: value, lime: true },
            { label: 'Активов', value: count },
            { label: 'Свободно', value: formatPrice(cash) },
          ]} /></Reveal>
          <Reveal delay={120}>
            <section className="card card--lavender">
              <span className="tag tag--paper tag--mono"><Diamond width={9} height={9} />Подсказка</span>
              <h2 className="info-title">Как считается стоимость</h2>
              <p className="aside-text aside-text--on-lavender">Количество каждого мема умножается на его текущую цену на бирже.</p>
            </section>
          </Reveal>
        </div>
      </div>

      <Reveal delay={80}>
        <section className="card" aria-labelledby="assets-title">
          <CardLabel>01 / Активы</CardLabel>
          <h2 id="assets-title" className="section-title card-heading">Мои мемы</h2>
          <div className="filters">
            <div className="filter">
              <Listbox
                ariaLabel="Фильтр по активу"
                value={asset}
                onChange={setAsset}
                options={[
                  { value: 'all', label: 'Все активы' },
                  ...held.map((m) => ({ value: m.id, label: m.ticker })),
                ]}
              />
            </div>
          </div>
          <div className="table-scroll">
          <table className="data-table">
            <thead><tr><th scope="col">Мем</th><th scope="col" className="col-right">Кол-во</th><th scope="col" className="col-right">Стоимость</th><th scope="col" className="col-right">За 24 ч</th><th scope="col" className="col-right">Уведомл.</th></tr></thead>
            <tbody>
              {rows.map((m) => {
                const qty = holdings[m.ticker.toUpperCase()]?.qty ?? 0
                return (
                  <tr key={m.id}>
                    <td><MemeCell meme={m} /></td>
                    <td className="col-num col-right">{formatInt(qty)}</td>
                    <td className="price col-right">{formatPrice(qty * m.price)}</td>
                    <td className={`change col-right change--${changeDirection(m.change24h)}`}>{formatChange(m.change24h)}</td>
                    <td className="col-right"><TickerAlertButton ticker={m.ticker} compact /></td>
                  </tr>
                )
              })}
              {rows.length === 0 && <tr><td colSpan={5} className="empty">Пока нет мемов. Купите первый на странице «Торговля».</td></tr>}
            </tbody>
          </table>
          </div>
        </section>
      </Reveal>
    </ExchangeShell>
  )
}
