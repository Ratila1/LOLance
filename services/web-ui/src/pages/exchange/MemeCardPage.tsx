import { useEffect, useState } from 'react'
import { Navigate, useParams } from 'react-router-dom'
import { fetchOrderBook, fetchTrades, type OrderBookDto, type TradeDto } from '@/api/exchange'
import { CardLabel, ExchangeShell, InfoCard } from '@/components/exchange/parts'
import { PriceChart } from '@/components/exchange/PriceChart'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { MemeTile } from '@/components/ui/MemeTile'
import { Reveal } from '@/components/ui/Reveal'
import { MEME_ABOUT, MEME_IMAGES, getMeme } from '@/data/memes'
import { demoTrades } from '@/data/series'
import { useExchange } from '@/store/ExchangeContext'
import { formatPrice } from '@/utils/format'

export default function MemeCardPage() {
  const { id = 'capy' } = useParams()
  const { getInstrument, isLive, loading } = useExchange()
  const meme = getInstrument(id)
  const [liveTrades, setLiveTrades] = useState<TradeDto[]>([])
  const [orderBook, setOrderBook] = useState<OrderBookDto | null>(null)

  useEffect(() => {
    if (!isLive || !meme) return
    const controller = new AbortController()
    Promise.all([
      fetchTrades({ ticker: meme.ticker, mine: false, size: 10, signal: controller.signal }).catch(() => []),
      fetchOrderBook(meme.ticker, 5, controller.signal).catch(() => null),
    ]).then(([tradesRes, bookRes]) => {
      if (controller.signal.aborted) return
      setLiveTrades(tradesRes)
      setOrderBook(bookRes)
    })
    return () => controller.abort()
  }, [isLive, meme])

  if (!loading && !meme) return <Navigate to="/exchange" replace />
  if (!meme) {
    return (
      <ExchangeShell label="02 / Биржа" title="Загрузка…" lead="Загружаем карточку инструмента.">
        <div className="card"><p>Загрузка…</p></div>
      </ExchangeShell>
    )
  }

  const demoMeme = getMeme(meme.id)
  const fallbackImage = demoMeme ? MEME_IMAGES[demoMeme.id] : undefined
  const aboutText = meme.description || (demoMeme ? MEME_ABOUT[demoMeme.id] : `Инструмент ${meme.ticker} на бирже мемов.`)

  const tradesRows = isLive
    ? liveTrades.map((t) => ({
        key: t.tradeId,
        time: new Date(t.executedAt).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' }),
        side: 'Сделка',
        qty: t.quantity,
        price: t.priceMinor / 100,
      }))
    : demoMeme
      ? demoTrades(demoMeme).map((t) => ({
          key: t.time,
          time: t.time,
          side: t.side === 'buy' ? 'Покупка' : 'Продажа',
          qty: t.qty,
          price: t.price,
        }))
      : []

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
                  {tradesRows.map((t) => (
                    <tr key={t.key}>
                      <td className="col-num strong">{t.time}</td>
                      <td>{t.side}</td>
                      <td className="col-num">{t.qty} {meme.ticker}</td>
                      <td className="price">{formatPrice(t.price)}</td>
                    </tr>
                  ))}
                  {tradesRows.length === 0 && (
                    <tr><td colSpan={4} className="empty">Сделок пока нет.</td></tr>
                  )}
                </tbody>
              </table>
              <p className="table-note">
                {isLive ? 'Данные биржи в реальном времени.' : 'Демо-сделки, сгенерированные для примера.'}
              </p>
            </section>
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="Профиль актива" title="О меме" delay={60}>
            {meme.imageUrl ? (
              <div className="media-frame"><img src={meme.imageUrl} alt={meme.name} width={1152} height={768} loading="lazy" /></div>
            ) : fallbackImage ? (
              <div className="media-frame"><img src={fallbackImage.src} alt={fallbackImage.alt} width={1152} height={768} loading="lazy" /></div>
            ) : (
              <div className="media-frame media-frame--tile"><MemeTile id={meme.id} /></div>
            )}
            <p className="aside-name">{meme.name} / {meme.ticker}</p>
            <p className="aside-text">{aboutText}</p>
            {orderBook && (
              <div style={{ marginTop: 12 }}>
                <p className="aside-meta" style={{ marginBottom: 6 }}>
                  Стакан: {orderBook.bids.length} покупка · {orderBook.asks.length} продажа
                </p>
                {(orderBook.asks.length > 0 || orderBook.bids.length > 0) && (
                  <table className="data-table" style={{ fontSize: '0.82rem' }}>
                    <thead>
                      <tr>
                        <th scope="col">Сторона</th>
                        <th scope="col" className="col-right">Цена</th>
                        <th scope="col" className="col-right">Кол-во</th>
                      </tr>
                    </thead>
                    <tbody>
                      {orderBook.asks.slice(0, 3).reverse().map((lvl) => (
                        <tr key={`ask-${lvl.priceMinor}`}>
                          <td className="change change--down">Продажа</td>
                          <td className="price col-right">{formatPrice(lvl.priceMinor / 100)}</td>
                          <td className="col-num col-right">{lvl.quantity}</td>
                        </tr>
                      ))}
                      {orderBook.bids.slice(0, 3).map((lvl) => (
                        <tr key={`bid-${lvl.priceMinor}`}>
                          <td className="change change--up">Покупка</td>
                          <td className="price col-right">{formatPrice(lvl.priceMinor / 100)}</td>
                          <td className="col-num col-right">{lvl.quantity}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </div>
            )}
            <div className="aside-action" style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
              <ButtonLink to={`/exchange/trade?asset=${meme.id}`} variant="primary" icon="arrow">К торговле</ButtonLink>
              <TickerAlertButton ticker={meme.ticker} />
            </div>
          </InfoCard>
          <InfoCard label="Подсказка" title="О данных" delay={140}>
            <p className="aside-text">На графике показана цена актива за выбранный период.</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
