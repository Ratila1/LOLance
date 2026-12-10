import { useState } from 'react'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { getMeme } from '@/data/memes'
import { useExchange } from '@/store/ExchangeContext'
import { formatPrice, plural } from '@/utils/format'

export default function HistoryPage() {
  const { state } = useExchange()
  const [kind, setKind] = useState('all')
  const all = state.trades
  const buys = all.filter((t) => t.side === 'buy').length
  const sells = all.length - buys
  const rows = all.filter((t) => kind === 'all' || t.side === kind)
  const deals = (n: number) => `${n} ${plural(n, ['сделка', 'сделки', 'сделок'])}`

  return (
    <ExchangeShell label="06 / Биржа" title="История сделок" lead="Все исполненные покупки и продажи в одном месте.">
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="journal-title">
              <CardLabel>01 / Журнал</CardLabel>
              <h2 id="journal-title" className="section-title card-heading">Исполненные сделки</h2>
              <div className="filters">
                <label className="filter"><span className="sr-only">Тип операции</span>
                  <select value={kind} onChange={(e) => setKind(e.target.value)}>
                    <option value="all">Все операции</option><option value="buy">Покупки</option><option value="sell">Продажи</option>
                  </select></label>
                <label className="filter"><span className="sr-only">Период</span>
                  <select defaultValue="7d"><option value="7d">За 7 дней</option></select></label>
              </div>
              <table className="data-table">
                <thead><tr><th scope="col">Дата / актив</th><th scope="col">Сторона</th><th scope="col">Кол-во</th><th scope="col">На сумму</th></tr></thead>
                <tbody>
                  {rows.map((t) => (
                    <tr key={t.id} className="row-in">
                      <td className="strong">{t.date} · {getMeme(t.ticker)!.ticker}</td>
                      <td>{t.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                      <td className="col-num">{t.qty}</td>
                      <td className="price">{formatPrice(t.total)}</td>
                    </tr>
                  ))}
                  {rows.length === 0 && <tr><td colSpan={4} className="empty">Сделок пока нет.</td></tr>}
                </tbody>
              </table>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'За 7 дней', value: deals(all.length), lime: true },
              { label: 'Покупки', value: String(buys) },
              { label: 'Продажи', value: String(sells) },
            ]} />
          </Reveal>
        </div>
        <div className="stack">
          <InfoCard label="Сводка" title="Итоги за 7 дней" delay={60}>
            <p className="aside-big">{deals(all.length)}</p>
            <p className="aside-text">{buys} {plural(buys, ['покупка', 'покупки', 'покупок'])} · {sells} {plural(sells, ['продажа', 'продажи', 'продаж'])}</p>
            <div className="aside-action"><ButtonLink to="/exchange/portfolio" variant="primary" icon="arrow-up-right">Открыть портфель</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title="Только исполненные" delay={140}>
            <p className="aside-text">Ожидающие операции находятся в разделе «Заявки».</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
