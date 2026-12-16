import { useState } from 'react'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { MEMES, getMeme } from '@/data/memes'
import { useExchange } from '@/store/ExchangeContext'
import { reservedCash, reservedUnits } from '@/store/exchangeLogic'
import { formatPrice, plural } from '@/utils/format'

export default function OrdersPage() {
  const { state, cancel } = useExchange()
  const [asset, setAsset] = useState('all')
  const [side, setSide] = useState('all')
  const rows = state.orders.filter((o) => (asset === 'all' || o.ticker === asset) && (side === 'all' || o.side === side))
  const buys = state.orders.filter((o) => o.side === 'buy')
  const units = MEMES.map((m) => ({ m, n: reservedUnits(state, m.id) })).filter((x) => x.n > 0)
  const unitsText = units.length ? units.map((x) => `${x.n} ${x.m.ticker}`).join(', ') : '—'
  const n = state.orders.length

  return (
    <ExchangeShell label="05 / Биржа" title="Открытые заявки" lead="Проверяйте, какие заявки ещё ждут исполнения.">
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="queue-title">
              <CardLabel>01 / Очередь</CardLabel>
              <h2 id="queue-title" className="section-title card-heading">Активные заявки</h2>
              <div className="filters">
                <label className="filter"><span className="sr-only">Актив</span>
                  <select value={asset} onChange={(e) => setAsset(e.target.value)}>
                    <option value="all">Все активы</option>{MEMES.map((m) => <option key={m.id} value={m.id}>{m.ticker}</option>)}
                  </select></label>
                <label className="filter"><span className="sr-only">Сторона</span>
                  <select value={side} onChange={(e) => setSide(e.target.value)}>
                    <option value="all">Все стороны</option><option value="buy">Покупка</option><option value="sell">Продажа</option>
                  </select></label>
              </div>
              <table className="data-table">
                <thead><tr><th scope="col">Актив</th><th scope="col">Сторона</th><th scope="col">Цена</th><th scope="col" className="col-right">Действие</th></tr></thead>
                <tbody>
                  {rows.map((o) => {
                    const m = getMeme(o.ticker)!
                    return (
                      <tr key={o.id} className="row-in">
                        <td className="strong">{m.ticker} · {o.qty} шт.</td>
                        <td>{o.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                        <td className="price">{formatPrice(o.price)}</td>
                        <td className="col-right"><button type="button" className="btn btn--sm btn--pink" onClick={() => cancel(o.id)} aria-label={`Отменить заявку: ${m.ticker}, ${o.qty} шт.`}>Отменить</button></td>
                      </tr>
                    )
                  })}
                  {rows.length === 0 && <tr><td colSpan={4} className="empty">Нет открытых заявок.</td></tr>}
                </tbody>
              </table>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Открытые', value: `${n} ${plural(n, ['заявка', 'заявки', 'заявок'])}`, lime: true },
              { label: 'Резерв в М', value: formatPrice(reservedCash(state)) },
              { label: 'Резерв в мемах', value: unitsText },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="Сводка" title="Зарезервировано" delay={60}>
            <p className="aside-big">{formatPrice(reservedCash(state))}</p>
            <p className="aside-text">Мемокоины в {buys.length} {plural(buys.length, ['заявке', 'заявках', 'заявках'])} на покупку. {units.length ? `В продаже отдельно зарезервировано ${unitsText}.` : 'Мемы под продажу не зарезервированы.'}</p>
            <div className="aside-action"><ButtonLink to="/exchange/trade" variant="primary" icon="arrow-up-right">Новая заявка</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title="Статус заявок" delay={140}>
            <p className="aside-text">Лимитная заявка ждёт подходящей цены. После отмены резерв освобождается.</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
