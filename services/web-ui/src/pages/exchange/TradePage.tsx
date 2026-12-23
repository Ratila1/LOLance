import { useEffect, useId, useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router-dom'
import { fetchOrderBook, fetchTickerLive, type OrderBookDto } from '@/api/exchange'
import { CardLabel, ExchangeShell, InfoCard } from '@/components/exchange/parts'
import { MemeTile } from '@/components/ui/MemeTile'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { Listbox } from '@/components/ui/Listbox'
import { Reveal } from '@/components/ui/Reveal'
import { useSlidingIndicator } from '@/components/ui/useSlidingIndicator'
import { useAuth } from '@/store/AuthContext'
import { useExchange, type PlaceResult } from '@/store/ExchangeContext'
import { useToast } from '@/store/ToastContext'
import type { OrderType, Side } from '@/store/exchangeLogic'
import { formatPrice } from '@/utils/format'
import { orderStatusLabel, orderStatusReasonLabel } from '@/utils/orders'

function priceInputValue(price: number): string {
  if (!Number.isFinite(price)) return ''
  return String(Number(price.toFixed(2)))
}

function orderResultTitle(status: string): string {
  switch (status) {
    case 'FILLED':
      return 'Заявка исполнена'
    case 'PARTIALLY_FILLED':
      return 'Заявка частично исполнена'
    case 'REJECTED':
      return 'Заявка отклонена'
    case 'CANCELLED':
      return 'Заявка отменена'
    case 'OPEN':
      return 'Заявка размещена'
    default:
      return `Статус заявки: ${orderStatusLabel(status)}`
  }
}

function TradeOrderBook({ ticker, refreshKey }: { ticker: string; refreshKey: number }) {
  const { status } = useExchange()
  const [book, setBook] = useState<OrderBookDto | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (status !== 'live') {
      setBook(null)
      setError(null)
      setLoading(false)
      return
    }
    const controller = new AbortController()
    setLoading(true)
    setError(null)
    fetchTickerLive(ticker, { depth: 8, tradeSize: 10, signal: controller.signal })
      .then((live) => {
        if (controller.signal.aborted) return
        if (live.orderBook) {
          setBook(live.orderBook)
        } else {
          setBook(null)
        }
      })
      .catch(() => {
        if (controller.signal.aborted) return
        // Фолбэк для старого BFF без единого tickerLive.
        return fetchOrderBook(ticker, 8, controller.signal)
          .then((res) => {
            if (!controller.signal.aborted) setBook(res)
          })
          .catch((err: unknown) => {
            if (!controller.signal.aborted) {
              setError(err instanceof Error ? err.message : 'Не удалось загрузить стакан.')
            }
          })
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
    return () => controller.abort()
  }, [status, ticker, refreshKey, attempt])

  return (
    <section className="card" aria-labelledby="orderbook-title">
      <div className="section-head">
        <div>
          <CardLabel>02 / Стакан</CardLabel>
          <h2 id="orderbook-title" className="section-title card-heading">Стакан {ticker}</h2>
        </div>
        <button type="button" className="btn btn--sm" onClick={() => setAttempt((value) => value + 1)} disabled={loading}>
          Обновить
        </button>
      </div>
      {loading ? (
        <div className="skeleton-row" aria-busy="true">
          <span className="skeleton" />
          <span className="skeleton" />
          <span className="skeleton" />
        </div>
      ) : error ? (
        <div className="empty-state">
          <p className="empty-state__text">{error}</p>
          <button type="button" className="btn btn--sm" onClick={() => setAttempt((value) => value + 1)}>
            Повторить
          </button>
        </div>
      ) : !book || (book.bids.length === 0 && book.asks.length === 0) ? (
        <p className="empty">Стакан пока пуст. Рыночная заявка сейчас будет отклонена.</p>
      ) : (
        <div className="table-scroll">
          <table className="data-table order-book__table">
            <caption className="sr-only">Стакан {ticker}</caption>
            <thead>
              <tr><th scope="col">Сторона</th><th scope="col" className="col-right">Цена</th><th scope="col" className="col-right">Кол-во</th></tr>
            </thead>
            <tbody>
              {book.asks.slice(0, 5).reverse().map((lvl) => (
                <tr key={`ask-${lvl.priceMinor}-${lvl.quantity}`}>
                  <td className="change change--down">Продажа</td>
                  <td className="price col-right">{formatPrice(lvl.priceMinor / 100)}</td>
                  <td className="col-num col-right">{lvl.quantity}</td>
                </tr>
              ))}
              {book.bids.slice(0, 5).map((lvl) => (
                <tr key={`bid-${lvl.priceMinor}-${lvl.quantity}`}>
                  <td className="change change--up">Покупка</td>
                  <td className="price col-right">{formatPrice(lvl.priceMinor / 100)}</td>
                  <td className="col-num col-right">{lvl.quantity}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="table-note">
        {book?.asOf && !Number.isNaN(new Date(book.asOf).getTime())
          ? `Обновлено ${new Date(book.asOf).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })}`
          : 'Глубина 5 уровней.'}
      </p>
    </section>
  )
}

export default function TradePage() {
  const { isAuthenticated } = useAuth()
  const {
    status, error, accountError, accountLoading, instruments, cash, reservedCashAmount, holdings, place,
    isLive, isDemo, isStale, refreshMarket,
  } = useExchange()
  const [params, setSearchParams] = useSearchParams()
  const assetParam = params.get('asset') ?? ''
  const [selectedId, setSelectedId] = useState<string | null>(assetParam || null)
  const [side, setSide] = useState<Side>('buy')
  const [type, setType] = useState<OrderType>('limit')
  const [qty, setQty] = useState('5')
  const [limit, setLimit] = useState('')
  const [limitEdited, setLimitEdited] = useState(false)
  const [submitStatus, setSubmitStatus] = useState<PlaceResult | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [refreshKey, setRefreshKey] = useState(0)
  const { push: toast } = useToast()
  const sideSeg = useSlidingIndicator<HTMLDivElement>([side])
  const uid = useId()

  const meme = instruments.find((i) => i.id === (selectedId ?? assetParam)) ?? instruments[0]
  const parsedQty = Number(qty)
  const displayedLimit = limitEdited ? limit : meme ? priceInputValue(meme.price) : ''
  const parsedLimit = displayedLimit ? Number(displayedLimit.replace(',', '.')) : undefined
  const unitPrice = type === 'limit' && parsedLimit ? parsedLimit : (meme?.price ?? 0)
  const sum = Number.isFinite(parsedQty) && parsedQty > 0 ? unitPrice * parsedQty : 0
  const holding = meme ? holdings[meme.ticker.toUpperCase()] : undefined
  const held = holding ? Math.max(0, holding.qty) : 0
  const reserved = holding ? Math.max(0, holding.reservedQty) : 0
  const available = Math.max(0, held - reserved)
  const marketLoading = status === 'loading'
  const marketError = status === 'error' && instruments.length === 0
  const sellBlocked = side === 'sell' && available <= 0
  const allHeldReserved = sellBlocked && held > 0 && reserved > 0
  const sellBlockedMessage = meme
    ? allHeldReserved
      ? `Все доступные мемы ${meme.ticker} уже выставлены на продажу (в заявках: ${reserved}). Отмените заявку в разделе «Заявки», чтобы выставить ещё.`
      : `Нет доступных мемов ${meme.ticker} для продажи. Сначала купите мем на вкладке «Купить».`
    : ''
  const delisted = meme?.status === 'DELISTED'

  useEffect(() => {
    if (assetParam && instruments.some((i) => i.id === assetParam)) setSelectedId(assetParam)
  }, [assetParam, instruments])

  useEffect(() => {
    if (!meme || limitEdited) return
    setLimit(priceInputValue(meme.price))
  }, [meme?.id, meme?.price, limitEdited])

  const clientError = (() => {
    if (!meme) return 'Инструмент не найден.'
    if (!Number.isInteger(parsedQty) || parsedQty <= 0) return 'Укажите целое количество больше нуля.'
    if (type === 'limit' && (!parsedLimit || parsedLimit <= 0)) return 'Укажите лимитную цену больше нуля.'
    if (side === 'sell' && available <= 0) {
      return sellBlockedMessage
    }
    if (side === 'sell' && parsedQty > available) {
      return `Доступно для продажи: ${available} ${meme.ticker}.`
    }
    if (side === 'buy' && Number.isFinite(sum) && sum > cash + 1e-9) {
      return `Недостаточно средств: доступно ${formatPrice(cash)}.`
    }
    return null
  })()

  const memoQty = Number.isInteger(parsedQty) && parsedQty > 0 ? parsedQty : 1
  const maxOrderQty =
    side === 'sell'
      ? available
      : unitPrice > 0 && Number.isFinite(unitPrice)
        ? Math.max(0, Math.floor((cash + 1e-9) / unitPrice))
        : 0
  const applyQtyRatio = (ratio: number) => {
    if (maxOrderQty <= 0) return
    setQty(String(Math.max(1, Math.floor(maxOrderQty * ratio))))
    setSubmitStatus(null)
  }

  const selectAsset = (id: string) => {
    setSelectedId(id)
    setSearchParams({ asset: id })
    setLimitEdited(false)
    setSubmitStatus(null)
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (!meme || submitting) return
    if (clientError) {
      setSubmitStatus({ ok: false, message: clientError })
      return
    }
    setSubmitting(true)
    try {
      const result = await place({
        ticker: meme.id,
        side,
        type,
        qty: parsedQty,
        limitPrice: type === 'limit' ? parsedLimit : undefined,
      })
      setSubmitStatus(result)
      if (result.ok) toast('Готово: заявка обработана', { tone: 'success' })
      else toast('Заявка не исполнена — подробности в форме', { tone: 'error' })
      if (result.order || result.ok) setRefreshKey((value) => value + 1)
    } finally {
      setSubmitting(false)
    }
  }

  if (marketLoading) {
    return (
      <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Загружаем инструменты и рынок.">
        <div className="card" aria-busy="true">
          <p className="aside-text" role="status">Загружаем торговлю…</p>
          <div className="skeleton-row">
            <span className="skeleton" />
            <span className="skeleton" />
          </div>
        </div>
      </ExchangeShell>
    )
  }

  if (marketError) {
    return (
      <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Данные биржи временно недоступны.">
        <div className="card" role="alert">
          <h2 className="section-title card-heading">Биржу не удалось загрузить</h2>
          <p className="empty-state__text">{error ?? 'Проверьте соединение.'}</p>
          <div className="aside-action">
            <button type="button" className="btn btn--primary" onClick={() => void refreshMarket()}>Повторить</button>
          </div>
        </div>
      </ExchangeShell>
    )
  }

  if (!meme) {
    return (
      <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="На бирже пока нет доступных инструментов.">
        <div className="card">
          <h2 className="section-title card-heading">Нет инструментов</h2>
          <p className="empty-state__text">Попробуйте обновить данные позже или выбрать другой актив.</p>
          <div className="aside-action">
            <button type="button" className="btn btn--primary" onClick={() => void refreshMarket()}>Обновить</button>
          </div>
        </div>
      </ExchangeShell>
    )
  }

  const resultReason = submitStatus?.order?.statusReason
  const resultReasonText = orderStatusReasonLabel(resultReason)

  return (
    <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Выберите актив, направление и тип заявки — проверьте оценку перед отправкой.">
      {isDemo && (
        <div className="notice notice--demo" role="status">
          <strong>Демо-режим.</strong> Заявки учебные: они не отправляются на биржу, баланс виртуальный.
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
        </div>
      )}
      {isLive && !isAuthenticated && (
        <div className="social-status-banner">
          <span>Для реальных заявок на бирже войдите в аккаунт. </span>
          <ButtonLink to="/login" size="sm" variant="primary">Войти</ButtonLink>
        </div>
      )}

      <div className="trade-grid">
        <div className="stack">
          <Reveal>
            <form className="card trade-form" onSubmit={submit} noValidate aria-labelledby="order-title">
              <CardLabel>01 / Торговля</CardLabel>
              <h2 id="order-title" className="section-title card-heading">Новая заявка</h2>

              <div className="trade-asset">
                <MemeTile id={meme.id} imageUrl={meme.imageUrl} />
                <div className="trade-asset__meta">
                  <span className="trade-asset__name">{meme.name}</span>
                  <span className="trade-asset__ticker">{meme.ticker}</span>
                </div>
                <div className="trade-asset__quote">
                  <span>{formatPrice(meme.price)}</span>
                  <span className={`change change--${meme.change24h > 0 ? 'up' : meme.change24h < 0 ? 'down' : 'flat'}`}>
                    {meme.change24h > 0 ? '+' : meme.change24h < 0 ? '−' : ''}{Math.abs(meme.change24h).toFixed(1)}%
                  </span>
                </div>
              </div>

              <span className="field-label">Актив</span>
              <Listbox
                className="listbox--field"
                id={`${uid}-asset`}
                ariaLabel="Актив"
                value={meme.id}
                onChange={selectAsset}
                options={instruments.map((m) => ({
                  value: m.id,
                  label: `${m.name} · ${m.ticker}`,
                }))}
              />

              <div
                ref={sideSeg.ref}
                className="seg seg--gap seg--sliding"
                role="group"
                aria-label="Направление заявки"
              >
                <button type="button" className="seg__btn seg__btn--buy" aria-pressed={side === 'buy'} onClick={() => { setSide('buy'); setSubmitStatus(null) }}>Купить</button>
                <button type="button" className="seg__btn seg__btn--sell" aria-pressed={side === 'sell'} onClick={() => { setSide('sell'); setSubmitStatus(null) }}>Продать</button>
              </div>

              <div className="field-list">
                <div className="field-row">
                  <label htmlFor={`${uid}-type`}>Тип заявки</label>
                  <select id={`${uid}-type`} value={type} onChange={(event) => { setType(event.target.value as OrderType); setSubmitStatus(null) }}>
                    <option value="limit">Лимитная</option>
                    <option value="market">Рыночная</option>
                  </select>
                </div>
                {type === 'limit' ? (
                  <div className="field-row">
                    <label htmlFor={`${uid}-limit`}>Лимитная цена, М</label>
                    <input
                      id={`${uid}-limit`}
                      inputMode="decimal"
                      placeholder={String(meme.price)}
                      value={displayedLimit}
                      onChange={(event) => { setLimit(event.target.value); setLimitEdited(true); setSubmitStatus(null) }}
                    />
                  </div>
                ) : null}
                <div className="field-row">
                  <label htmlFor={`${uid}-qty`}>Количество</label>
                  <div className="field-row__input field-row__input--qty">
                    <button
                      type="button"
                      className="stepper-btn"
                      aria-label="Уменьшить количество"
                      onClick={() => { setQty(String(Math.max(1, memoQty - 1))); setSubmitStatus(null) }}
                    >
                      −
                    </button>
                    <input
                      id={`${uid}-qty`}
                      inputMode="numeric"
                      value={qty}
                      onChange={(event) => { setQty(event.target.value.replace(/\D/g, '')); setSubmitStatus(null) }}
                      aria-describedby={`${uid}-qty-hint`}
                    />
                    <button
                      type="button"
                      className="stepper-btn"
                      aria-label="Увеличить количество"
                      onClick={() => { setQty(String(memoQty + 1)); setSubmitStatus(null) }}
                    >
                      +
                    </button>
                    {side === 'sell' && (
                      <button type="button" className="btn btn--sm" onClick={() => setQty(String(available))} disabled={available <= 0}>
                        Макс
                      </button>
                    )}
                  </div>
                </div>
                <div className="qty-presets" role="group" aria-label="Быстрый выбор количества">
                  {[0.25, 0.5, 0.75, 1].map((ratio) => (
                    <button
                      key={ratio}
                      type="button"
                      className="qty-preset"
                      onClick={() => applyQtyRatio(ratio)}
                      disabled={maxOrderQty <= 0}
                    >
                      {Math.round(ratio * 100)}%
                    </button>
                  ))}
                </div>
              </div>

              <p className="form-hint" role="note">
                {type === 'market'
                  ? 'Рыночная заявка исполняется по встречным заявкам. Если стакан пуст, она будет отклонена; неисполненный остаток отменяется.'
                  : 'Лимитная заявка встанет в стакан и будет ждать подходящей цены. Под неё резервируются средства или мемы.'}
              </p>
              <p id={`${uid}-qty-hint`} className="form-hint">
                {accountLoading
                  ? 'Обновляем счёт…'
                  : side === 'buy'
                    ? `Свободно: ${formatPrice(cash)} · В резерве: ${formatPrice(reservedCashAmount)}.`
                    : `Доступно для продажи: ${available} ${meme.ticker}.${holding ? ` Средняя цена: ${formatPrice(holding.avgPrice)}.` : ''}`}
              </p>
              {sellBlocked && (
                <p
                  className={`form-hint${allHeldReserved ? '' : ' form-hint--error'}`}
                  role={allHeldReserved ? 'note' : 'alert'}
                >
                  {sellBlockedMessage}
                </p>
              )}

              <div className="estimate"><span>Оценка суммы</span><output className="mono">{formatPrice(sum)}</output></div>

              {delisted && (
                <div className="form-msg form-msg--err" role="alert">Торги по инструменту {meme.ticker} остановлены (делистинг).</div>
              )}

              <button
                type="submit"
                className="btn btn--primary btn--block"
                disabled={submitting || delisted || (isLive && !isAuthenticated) || sellBlocked}
              >
                {submitting ? 'Отправка…' : `${side === 'buy' ? 'Купить' : 'Продать'} ${meme.ticker} →`}
              </button>

              <div
                className={`form-msg${submitStatus ? (submitStatus.ok ? ' form-msg--ok' : ' form-msg--err') : ''}`}
                role={submitStatus && !submitStatus.ok ? 'alert' : 'status'}
                aria-live="polite"
              >
                {submitStatus?.message}
              </div>
              <p className="table-note">
                {isLive ? 'Биржевая заявка отправляется через BFF. Рыночная цена может отличаться от оценки.' : 'Учебная заявка. Итоговая цена может измениться при исполнении.'}
              </p>
            </form>
          </Reveal>

          {submitStatus?.order && (
            <div className={`order-result${submitStatus.ok ? '' : ' order-result--error'}`} role="status">
              <p className="order-result__title">{orderResultTitle(submitStatus.order.status)}</p>
              <p className="aside-text">
                {submitStatus.order.ticker} · {submitStatus.order.side === 'buy' ? 'покупка' : 'продажа'} · {submitStatus.order.qty} шт. · {orderStatusLabel(submitStatus.order.status)}
              </p>
              {resultReasonText && <p className="order-result__reason">{resultReasonText}</p>}
              <div className="aside-actions">
                <ButtonLink to="/exchange/orders" size="sm">К заявкам</ButtonLink>
                <ButtonLink to="/exchange/history" size="sm">К истории</ButtonLink>
              </div>
              {submitStatus.accountUpdated === false && (
                <p className="aside-text">Счёт обновляется автоматически. Если данные не обновились, повторите запрос.</p>
              )}
            </div>
          )}
        </div>

        <div className="stack">
          <InfoCard label={isLive ? 'Счёт' : 'Учебный счёт'} title="Баланс и лимиты" delay={60}>
            <p className="aside-big">{formatPrice(cash)}</p>
            <p className="aside-text">
              Свободно: {formatPrice(cash)} · Резерв: {formatPrice(reservedCashAmount)}
              <br />
              {side === 'buy' ? `Доступно для покупки ${meme.ticker} по ${formatPrice(meme.price)}` : `Доступно для продажи: ${available} ${meme.ticker}`}
            </p>
            <div className="aside-actions">
              <ButtonLink to="/wallet" icon="arrow-up-right">Кошелёк</ButtonLink>
              <TickerAlertButton ticker={meme.ticker} />
            </div>
          </InfoCard>

          {isLive ? <TradeOrderBook ticker={meme.ticker} refreshKey={refreshKey} /> : (
            <InfoCard label="Демо" title="Стакан" delay={140}>
              <p className="aside-text">В демо-режиме стакан и живые сделки не отслеживаются: заявки учебные.</p>
            </InfoCard>
          )}

          <InfoCard label="Подсказка" title={type === 'market' ? 'Что значит рыночная?' : 'Что значит лимитная?'} delay={140}>
            <p className="aside-text">
              {type === 'market'
                ? 'Рыночная заявка исполняется по лучшей доступной цене; итоговая сумма может отличаться от оценки.'
                : 'Лимитная заявка ждёт подходящей цены и появляется в разделе «Заявки». Под неё резервируются средства или мемы.'}
            </p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
