import { useEffect, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import {
  fetchOrderBook,
  fetchTickerLive,
  fetchTrades,
  type OrderBookDto,
  type TradeDto,
} from '@/api/exchange'
import { CardLabel, ExchangeShell, InfoCard } from '@/components/exchange/parts'
import { MemeImage } from '@/components/ui/MemeImage'
import { PriceChart } from '@/components/exchange/PriceChart'
import { MemePicker } from '@/components/exchange/MemePicker'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { MEME_ABOUT, MEME_IMAGES, getMeme } from '@/data/memes'
import { demoTrades } from '@/data/series'
import { useExchange, type MarketInstrument } from '@/store/ExchangeContext'
import { formatPrice } from '@/utils/format'

function MemeNotFound({ onSelect }: { onSelect: (instrument: MarketInstrument) => void }) {
  return (
    <ExchangeShell label="02 / Биржа" title="Мем не найден" lead="Инструмента с таким тикером или id нет. Выберите другой мем из списка.">
      <div className="card">
        <CardLabel>02 / Карточка мема</CardLabel>
        <h2 className="section-title card-heading">Мем не найден</h2>
        <p className="empty-state__text" style={{ marginTop: 10 }}>
          Ссылка может быть устаревшей, или инструмент снят с биржи. Выберите другой мем ниже.
        </p>
        <div style={{ marginTop: 16 }}>
          <MemePicker onSelect={onSelect} />
        </div>
        <div className="aside-action" style={{ marginTop: 16 }}>
          <ButtonLink to="/exchange" variant="secondary" icon="arrow">На рынок</ButtonLink>
        </div>
      </div>
    </ExchangeShell>
  )
}

export default function MemeCardPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const { status, isLive, error, instruments, getInstrument, refreshMarket } = useExchange()
  const loading = status === 'loading'
  const meme = id ? getInstrument(id) : undefined
  const [liveTrades, setLiveTrades] = useState<TradeDto[]>([])
  const [orderBook, setOrderBook] = useState<OrderBookDto | null>(null)

  useEffect(() => {
    if (!isLive || !meme) return
    let active = true
    const controller = new AbortController()
    setLiveTrades([])
    setOrderBook(null)

    const loadBookAndTrades = (signal?: AbortSignal) => {
      fetchTickerLive(meme.ticker, { depth: 5, tradeSize: 10, signal })
        .then((live) => {
          if (!active || signal?.aborted) return
          setLiveTrades(live.trades)
          setOrderBook(live.orderBook)
        })
        .catch(() => {
          if (!active || signal?.aborted) return
          // Фолбэк для старого BFF без единого tickerLive.
          Promise.all([
            fetchTrades({ ticker: meme.ticker, mine: false, size: 10, signal }).catch(() => []),
            fetchOrderBook(meme.ticker, 5, signal).catch(() => null),
          ]).then(([tradesRes, bookRes]) => {
            if (!active || signal?.aborted) return
            setLiveTrades(tradesRes)
            setOrderBook(bookRes)
          })
        })
    }

    loadBookAndTrades(controller.signal)
    const timer = window.setInterval(() => {
      if (typeof document !== 'undefined' && document.visibilityState !== 'visible') return
      loadBookAndTrades()
    }, 2_500)

    return () => {
      active = false
      controller.abort()
      window.clearInterval(timer)
    }
  }, [isLive, meme?.ticker])

  if (!id) {
    return (
      <ExchangeShell label="02 / Биржа" title="Карточка мема" lead="Выберите мем, чтобы открыть его котировки и сделки.">
        <div className="card">
          <CardLabel>02 / Карточка мема</CardLabel>
          <h2 className="section-title card-heading">Какой мем интересует?</h2>
          <p className="aside-text" style={{ marginTop: 8 }}>
            Выберите мем из списка — откроется карточка с графиком, стаканом и последними сделками.
          </p>
          <div style={{ marginTop: 16 }}>
            <MemePicker onSelect={(instrument) => navigate(`/exchange/meme/${instrument.id}`)} />
          </div>
        </div>
      </ExchangeShell>
    )
  }

  if (loading) {
    return (
      <ExchangeShell label="02 / Биржа" title="Карточка мема" lead="Загружаем данные инструмента.">
        <div className="card" aria-busy="true">
          <p className="aside-text" role="status">Загружаем карточку…</p>
          <div className="skeleton-row">
            <span className="skeleton" />
            <span className="skeleton" />
          </div>
        </div>
      </ExchangeShell>
    )
  }

  if (!meme) {
    if (status === 'error' && instruments.length === 0) {
      return (
        <ExchangeShell label="02 / Биржа" title="Карточка мема" lead="Данные биржи временно недоступны.">
          <div className="card" role="alert">
            <h2 className="section-title card-heading">Биржу не удалось загрузить</h2>
            <p className="empty-state__text" style={{ marginTop: 10 }}>{error ?? 'Проверьте соединение.'}</p>
            <div className="aside-action">
              <button type="button" className="btn btn--primary" onClick={() => void refreshMarket()}>
                Повторить
              </button>
            </div>
          </div>
        </ExchangeShell>
      )
    }
    return <MemeNotFound onSelect={(instrument) => navigate(`/exchange/meme/${instrument.id}`)} />
  }

  const bestBid = orderBook?.bids?.[0]?.priceMinor
  const bestAsk = orderBook?.asks?.[0]?.priceMinor
  const orderBookMid =
    bestBid && bestBid > 0 && bestAsk && bestAsk >= bestBid
      ? Math.round((bestBid + bestAsk) / 2) / 100
      : null
  const displayMeme: MarketInstrument =
    isLive && !meme.hasTrades && orderBookMid !== null && orderBook?.ticker.toUpperCase() === meme.ticker.toUpperCase()
      ? { ...meme, price: orderBookMid }
      : meme

  const demoMeme = getMeme(meme.id)
  const fallbackImage = demoMeme ? MEME_IMAGES[demoMeme.id] : undefined
  const imageSrc = meme.imageUrl ?? fallbackImage?.src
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
              <PriceChart key={meme.id} meme={displayMeme} />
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
            <div className="media-frame">
              <MemeImage
                src={imageSrc}
                alt={meme.name}
                className="meme-media__img"
                imgClassName="meme-media__img"
                fallback={<div className="meme-media__fallback"><span>{meme.ticker}</span></div>}
              />
            </div>
            <p className="aside-name">{meme.name} / {meme.ticker}</p>
            <p className="aside-text">{aboutText}</p>
            <div className="order-book">
              <p className="order-book__meta">
                Стакан: {orderBook ? `${orderBook.bids.length} покупка · ${orderBook.asks.length} продажа` : 'загрузка…'}
              </p>
              {orderBook && (orderBook.asks.length > 0 || orderBook.bids.length > 0) && (
                <table className="data-table order-book__table">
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
            <div className="aside-actions">
              <ButtonLink to={`/exchange/trade?asset=${meme.id}`} variant="primary" icon="arrow">К торговле</ButtonLink>
              <TickerAlertButton ticker={meme.ticker} />
            </div>
          </InfoCard>
          <InfoCard label="Подсказка" title="О данных" delay={140}>
            <p className="aside-text">
              {isLive
                ? meme.hasTrades
                  ? 'На графике цена реальных сделок за выбранный период.'
                  : 'Сделок пока нет: цена и график показывают индикативные котировки маркет-мейкера по хайпу и стакану.'
                : 'Демо-карточка: график и сделки сгенерированы для примера.'}
            </p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
