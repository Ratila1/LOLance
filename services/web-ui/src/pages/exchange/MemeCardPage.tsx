import { Navigate, useParams } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard } from '@/components/exchange/parts'
import { PriceChart } from '@/components/exchange/PriceChart'
import { ButtonLink } from '@/components/ui/Button'
import { MemeTile } from '@/components/ui/MemeTile'
import { Reveal } from '@/components/ui/Reveal'
import { MEME_ABOUT, MEME_IMAGES, getMeme } from '@/data/memes'
import { demoTrades } from '@/data/series'
import { formatPrice } from '@/utils/format'

export default function MemeCardPage() {
  const { id = 'capy' } = useParams()
  const meme = getMeme(id)
  if (!meme) return <Navigate to="/exchange" replace />
  const image = MEME_IMAGES[meme.id]
  const trades = demoTrades(meme)

  return (
    <ExchangeShell label="02 / Биржа" title={meme.name} lead={`Котировки, график и последние сделки по мему ${meme.ticker}.`}>
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card">
              <CardLabel>01 / Котировки</CardLabel>
              <h2 className="section-title card-heading">График {meme.ticker}</h2>
              <PriceChart key={meme.id} meme={meme} />
            </section>
          </Reveal>
          <Reveal delay={80}>
            <section className="card" aria-labelledby="trades-title">
              <CardLabel>02 / Лента сделок</CardLabel>
              <h2 id="trades-title" className="section-title card-heading">Последние сделки {meme.ticker}</h2>
              <table className="data-table">
                <thead><tr><th scope="col">Время</th><th scope="col">Сторона</th><th scope="col">Объём</th><th scope="col">Цена</th></tr></thead>
                <tbody>
                  {trades.map((t) => (
                    <tr key={t.time}>
                      <td className="col-num strong">{t.time}</td>
                      <td>{t.side === 'buy' ? 'Покупка' : 'Продажа'}</td>
                      <td className="col-num">{t.qty} {meme.ticker}</td>
                      <td className="price">{formatPrice(t.price)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <p className="table-note">Демо-сделки, сгенерированные для примера.</p>
            </section>
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="Профиль актива" title="О меме" delay={60}>
            {image ? (
              <div className="media-frame"><img src={image.src} alt={image.alt} width={1152} height={768} loading="lazy" /></div>
            ) : (
              <div className="media-frame media-frame--tile"><MemeTile id={meme.id} /></div>
            )}
            <p className="aside-name">{meme.name} / {meme.ticker}</p>
            <p className="aside-text">{MEME_ABOUT[meme.id]}</p>
            <div className="aside-action"><ButtonLink to={`/exchange/trade?asset=${meme.id}`} variant="primary" icon="arrow">К торговле</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title="О данных" delay={140}>
            <p className="aside-text">На графике показана учебная цена за выбранный период.</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
