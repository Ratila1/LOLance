import { useExchange } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'
import { ButtonLink } from '../ui/Button'
import { MemeTile } from '../ui/MemeTile'
import { Sparkline } from '../ui/Sparkline'

export function MarketCard() {
  const { instruments, isLive } = useExchange()
  const topRows = instruments.slice(0, 4)

  return (
    <section className="card" aria-labelledby="market-title">
      <div className="section-head">
        <div>
          <p className="eyebrow">01 / Биржа</p>
          <h2 id="market-title" className="section-title" style={{ marginTop: 6 }}>Рынок мемов</h2>
        </div>
        <ButtonLink to="/exchange" variant="primary" size="sm" icon="arrow-up-right">Вся биржа</ButtonLink>
      </div>

      <table className="data-table market-table" style={{ marginTop: 16 }}>
        <caption className="sr-only">Котировки мемов за 24 часа</caption>
        <thead>
          <tr>
            <th scope="col">Мем</th>
            <th scope="col">Цена</th>
            <th scope="col">24 ч</th>
            <th scope="col" className="col-spark">Динамика</th>
          </tr>
        </thead>
        <tbody>
          {topRows.map((m) => {
            const dir = changeDirection(m.change24h)
            return (
              <tr key={m.id}>
                <td>
                  <div className="meme-cell">
                    <MemeTile id={m.id} imageUrl={m.imageUrl} />
                    <div>
                      <div className="meme-name">{m.name}</div>
                      <div className="meme-ticker">{m.ticker}</div>
                    </div>
                  </div>
                </td>
                <td className="price">{formatPrice(m.price)}</td>
                <td className={`change change--${dir}`} style={{ fontSize: '0.8rem' }}>{formatChange(m.change24h)}</td>
                <td className="col-spark"><Sparkline values={m.series} direction={dir} /></td>
              </tr>
            )
          })}
        </tbody>
      </table>
      <p className="table-note">
        {isLive ? 'Данные биржи · М — виртуальная валюта' : 'Демо-котировки · М — виртуальная валюта'}
      </p>
    </section>
  )
}
