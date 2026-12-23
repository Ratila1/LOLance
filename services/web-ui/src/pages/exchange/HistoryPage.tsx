import { useState } from 'react'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { Listbox } from '@/components/ui/Listbox'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { formatPrice, plural } from '@/utils/format'

export default function HistoryPage() {
  const { isAuthenticated } = useAuth()
  const { trades, isLive } = useExchange()
  const [kind, setKind] = useState('all')
  const buys = trades.filter((t) => t.side === 'buy').length
  const sells = trades.length - buys
  const rows = trades.filter((t) => kind === 'all' || t.side === kind)
  const deals = (n: number) => `${n} ${plural(n, ['сделка', 'сделки', 'сделок'])}`

  return (
    <ExchangeShell label="06 / Биржа" title="История сделок" lead="Все исполненные покупки и продажи в одном месте.">
      {isLive && !isAuthenticated && (
        <div className="social-status-banner mb-16">
          <span>Войдите в аккаунт, чтобы увидеть историю своих сделок. </span>
          <ButtonLink to="/login" size="sm" variant="primary">Войти</ButtonLink>
        </div>
      )}

      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="journal-title">
              <CardLabel>01 / Журнал</CardLabel>
              <h2 id="journal-title" className="section-title card-heading">Исполненные сделки</h2>
              <div className="filters">
                <div className="filter">
                  <Listbox
                    ariaLabel="Тип операции"
                    value={kind}
                    onChange={setKind}
                    options={[
                      { value: 'all', label: 'Все операции' },
                      { value: 'buy', label: 'Покупки' },
                      { value: 'sell', label: 'Продажи' },
                    ]}
                  />
                </div>
              </div>
              <div className="table-scroll">
                <table className="data-table">
                  <thead><tr><th scope="col">Дата / актив</th><th scope="col">Сторона</th><th scope="col">Кол-во</th><th scope="col">На сумму</th></tr></thead>
                  <tbody>
                    {rows.map((t) => (
                      <tr key={t.id} className="row-in">
                        <td className="strong">{t.date} · {t.ticker}</td>
                        <td>{t.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                        <td className="col-num">{t.qty}</td>
                        <td className="price">{formatPrice(t.total)}</td>
                      </tr>
                    ))}
                    {rows.length === 0 && <tr><td colSpan={4} className="empty">Сделок пока нет.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Всего сделок', value: deals(trades.length), lime: true },
              { label: 'Покупки', value: String(buys) },
              { label: 'Продажи', value: String(sells) },
            ]} />
          </Reveal>
        </div>
        <div className="stack">
          <InfoCard label="Сводка" title="Итоги по журналу" delay={60}>
            <p className="aside-big">{deals(trades.length)}</p>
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
