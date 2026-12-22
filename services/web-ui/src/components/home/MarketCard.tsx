import { useEffect } from 'react'
import { useExchange } from '@/store/ExchangeContext'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'
import { ButtonLink } from '../ui/Button'
import { MemeTile } from '../ui/MemeTile'
import { Sparkline } from '../ui/Sparkline'

export function MarketCard() {
  const { status, error, isLive, isDemo, isStale, instruments, retryMarket, requestSeries } = useExchange()
  const loading = status === 'loading'
  const failed = status === 'error' && instruments.length === 0
  const topRows = instruments.slice(0, 4)
  const topTickers = topRows.map((m) => m.ticker).join(',')

  useEffect(() => {
    if (status !== 'live' || topRows.length === 0) return
    void requestSeries(topRows)
    // topRows получает новую ссылку на каждом тике котировок; следим за составом тикеров.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [status, topTickers, requestSeries])

  return (
    <section className="card" aria-labelledby="market-title">
      <div className="section-head">
        <div>
          <p className="eyebrow">01 / Биржа</p>
          <h2 id="market-title" className="section-title">Рынок мемов</h2>
        </div>
        <ButtonLink to="/exchange" variant="primary" size="sm" icon="arrow-up-right">Вся биржа</ButtonLink>
      </div>

      {loading ? (
        <table className="data-table market-table" aria-busy="true">
          <caption className="sr-only">Загрузка котировок</caption>
          <thead>
            <tr>
              <th scope="col">Мем</th>
              <th scope="col">Цена</th>
              <th scope="col">24 ч</th>
              <th scope="col" className="col-spark">Динамика</th>
            </tr>
          </thead>
          <tbody>
            {Array.from({ length: 4 }).map((_, row) => (
              <tr key={row}>
                {Array.from({ length: 3 }).map((_, cell) => (
                  <td key={cell}><span className="skeleton" /></td>
                ))}
                <td><span className="skeleton" /></td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : failed ? (
        <div className="empty-state" role="alert">
          <p className="empty-state__title">Биржу не удалось загрузить</p>
          <p className="empty-state__text">{error ?? 'Проверьте соединение и повторите попытку.'}</p>
          <button type="button" className="btn btn--primary" onClick={() => void retryMarket()}>Повторить</button>
        </div>
      ) : (
        <>
          {isStale && (
            <div className="notice notice--warn" role="status">
              Не удалось обновить данные: {error ?? 'неизвестная ошибка'}. Показаны последние успешные котировки.
            </div>
          )}
          <table className="data-table market-table">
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
                    <td className="col-spark"><Sparkline values={m.series} direction={dir} label={`Динамика ${m.ticker} за 24 часа`} /></td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </>
      )}

      <p className="table-note">
        {loading ? 'Загружаем данные…' : failed ? 'Данные недоступны' : `${topRows.length} ${topRows.length === 1 ? 'мем' : 'мемов'} · ${isDemo ? 'Демо-котировки' : isLive ? 'Данные биржи' : 'Данные недоступны'}`}
      </p>
    </section>
  )
}