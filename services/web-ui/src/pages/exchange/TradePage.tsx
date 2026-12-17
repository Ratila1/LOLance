import { useEffect, useId, useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { TickerAlertButton } from '@/components/notifications/TickerAlertButton'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange, type PlaceResult } from '@/store/ExchangeContext'
import { type OrderType, type Side } from '@/store/exchangeLogic'
import { formatPrice } from '@/utils/format'

export default function TradePage() {
  const { isAuthenticated } = useAuth()
  const { instruments, getInstrument, cash, holdings, place, isLive } = useExchange()
  const [params] = useSearchParams()
  const assetParam = params.get('asset') ?? ''
  const initial = getInstrument(assetParam)?.id ?? instruments[0]?.id ?? 'capy'
  const [side, setSide] = useState<Side>('buy')
  const [ticker, setTicker] = useState<string>(initial)
  const [type, setType] = useState<OrderType>('market')
  const [qty, setQty] = useState('5')
  const [limit, setLimit] = useState('')
  const [status, setStatus] = useState<PlaceResult | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const uid = useId()

  useEffect(() => {
    if (assetParam) {
      const matched = getInstrument(assetParam)
      if (matched) setTicker(matched.id)
    } else if (!getInstrument(ticker) && instruments[0]) {
      setTicker(instruments[0].id)
    }
  }, [assetParam, getInstrument, instruments, ticker])

  const meme = getInstrument(ticker) ?? instruments[0]
  const parsedQty = Number(qty)
  const parsedLimit = limit ? Number(limit.replace(',', '.')) : undefined
  const unitPrice = type === 'limit' && parsedLimit ? parsedLimit : (meme?.price ?? 0)
  const sum = Number.isFinite(parsedQty) && parsedQty > 0 ? unitPrice * parsedQty : 0
  const holding = meme ? holdings[meme.ticker.toUpperCase()] : undefined
  const available = holding ? Math.max(0, holding.qty - holding.reservedQty) : 0

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!meme || submitting) return
    setSubmitting(true)
    try {
      const res = await place({
        ticker: meme.id,
        side,
        type,
        qty: parsedQty,
        limitPrice: parsedLimit,
      })
      setStatus(res)
    } finally {
      setSubmitting(false)
    }
  }

  if (!meme) {
    return (
      <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Выберите тип заявки.">
        <div className="card"><p>Нет доступных инструментов.</p></div>
      </ExchangeShell>
    )
  }

  return (
    <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Выберите тип заявки и проверьте сумму в виртуальных мемокоинах.">
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <form className="card" onSubmit={submit} noValidate aria-labelledby="order-title">
              <CardLabel>01 / Торговля</CardLabel>
              <h2 id="order-title" className="section-title card-heading">Новая заявка</h2>

              {isLive && !isAuthenticated && (
                <div className="social-status-banner" style={{ marginBottom: 12 }}>
                  <span>Для реальных заявок на бирже войдите в аккаунт. </span>
                  <ButtonLink to="/login" size="sm" variant="primary">Войти</ButtonLink>
                </div>
              )}

              <div className="seg seg--gap" role="group" aria-label="Направление заявки">
                <button type="button" className="seg__btn" aria-pressed={side === 'buy'} onClick={() => setSide('buy')}>Купить</button>
                <button type="button" className="seg__btn" aria-pressed={side === 'sell'} onClick={() => setSide('sell')}>Продать</button>
              </div>

              <div className="field-list">
                <div className="field-row">
                  <label htmlFor={`${uid}-asset`}>Актив</label>
                  <select id={`${uid}-asset`} value={meme.id} onChange={(e) => setTicker(e.target.value)}>
                    {instruments.map((m) => <option key={m.id} value={m.id}>{m.name} · {m.ticker}</option>)}
                  </select>
                </div>
                <div className="field-row">
                  <label htmlFor={`${uid}-type`}>Тип заявки</label>
                  <select id={`${uid}-type`} value={type} onChange={(e) => setType(e.target.value as OrderType)}>
                    <option value="market">Рыночная</option><option value="limit">Лимитная</option>
                  </select>
                </div>
                {type === 'limit' && (
                  <div className="field-row">
                    <label htmlFor={`${uid}-limit`}>Лимитная цена, М</label>
                    <input id={`${uid}-limit`} inputMode="decimal" placeholder={String(meme.price)} value={limit} onChange={(e) => setLimit(e.target.value)} />
                  </div>
                )}
                <div className="field-row">
                  <label htmlFor={`${uid}-qty`}>Количество</label>
                  <input id={`${uid}-qty`} inputMode="numeric" value={qty} onChange={(e) => setQty(e.target.value.replace(/\D/g, ''))} aria-describedby={`${uid}-msg`} />
                </div>
              </div>

              <div className="estimate"><span>Оценка суммы</span><output className="mono">{formatPrice(sum)}</output></div>
              {meme.status === 'DELISTED' && (
                <div className="form-msg form-msg--err" role="alert" style={{ marginBottom: 8 }}>
                  Торги по инструменту {meme.ticker} остановлены (делистинг).
                </div>
              )}
              <button type="submit" className="btn btn--primary btn--block" disabled={submitting || meme.status === 'DELISTED'}>
                {side === 'buy' ? 'Купить' : 'Продать'} {meme.ticker} →
              </button>

              <div id={`${uid}-msg`} className={`form-msg${status ? (status.ok ? ' form-msg--ok' : ' form-msg--err') : ''}`} role={status && !status.ok ? 'alert' : 'status'} aria-live="polite">
                {status?.message}
              </div>
              <p className="table-note">
                {isLive ? 'Биржевая заявка отправляется через BFF.' : 'Учебная заявка. Итоговая цена может измениться при исполнении.'}
              </p>
            </form>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Доступно', value: formatPrice(cash), lime: true },
              { label: `Цена ${meme.ticker}`, value: formatPrice(meme.price) },
              { label: 'Тип', value: type === 'market' ? 'Рыночная' : 'Лимитная' },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label={isLive ? 'Счёт' : 'Учебный счёт'} title="Баланс и цена" delay={60}>
            <p className="aside-big">{formatPrice(cash)}</p>
            <p className="aside-text">{side === 'buy' ? `Доступно для покупки · ${meme.ticker} по ${formatPrice(meme.price)}` : `Доступно для продажи · ${available} ${meme.ticker}`}</p>
            <div className="aside-action" style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
              <ButtonLink to="/wallet" icon="arrow-up-right">Открыть кошелёк</ButtonLink>
              <TickerAlertButton ticker={meme.ticker} />
            </div>
          </InfoCard>
          <InfoCard label="Подсказка" title={type === 'market' ? 'Что значит рыночная?' : 'Что значит лимитная?'} delay={140}>
            <p className="aside-text">{type === 'market' ? 'Рыночная заявка исполняется по лучшей доступной цене.' : 'Лимитная заявка ждёт подходящей цены и появляется в разделе «Заявки». Под неё резервируются средства или мемы.'}</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
