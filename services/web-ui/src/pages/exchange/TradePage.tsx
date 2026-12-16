import { useId, useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { MEMES, getMeme, type MemeId } from '@/data/memes'
import { useExchange } from '@/store/ExchangeContext'
import { availableUnits, estimate, type OrderType, type Side } from '@/store/exchangeLogic'
import { formatPrice } from '@/utils/format'

export default function TradePage() {
  const { state, place } = useExchange()
  const [params] = useSearchParams()
  const initial = getMeme(params.get('asset') ?? '')?.id ?? 'capy'
  const [side, setSide] = useState<Side>('buy')
  const [ticker, setTicker] = useState<MemeId>(initial)
  const [type, setType] = useState<OrderType>('market')
  const [qty, setQty] = useState('5')
  const [limit, setLimit] = useState('')
  const [status, setStatus] = useState<{ ok: boolean; message: string } | null>(null)
  const uid = useId()

  const meme = getMeme(ticker)!
  const input = { ticker, side, type, qty: Number(qty), limitPrice: limit ? Number(limit.replace(',', '.')) : undefined }
  const sum = estimate(input)

  const submit = (e: FormEvent) => { e.preventDefault(); setStatus(place(input)) }

  return (
    <ExchangeShell label="03 / Биржа" title="Покупка и продажа" lead="Выберите тип заявки и проверьте сумму в учебных мемокоинах.">
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <form className="card" onSubmit={submit} noValidate aria-labelledby="order-title">
              <CardLabel>01 / Торговля</CardLabel>
              <h2 id="order-title" className="section-title card-heading">Новая заявка</h2>

              <div className="seg seg--gap" role="group" aria-label="Направление заявки">
                <button type="button" className="seg__btn" aria-pressed={side === 'buy'} onClick={() => setSide('buy')}>Купить</button>
                <button type="button" className="seg__btn" aria-pressed={side === 'sell'} onClick={() => setSide('sell')}>Продать</button>
              </div>

              <div className="field-list">
                <div className="field-row">
                  <label htmlFor={`${uid}-asset`}>Актив</label>
                  <select id={`${uid}-asset`} value={ticker} onChange={(e) => setTicker(e.target.value as MemeId)}>
                    {MEMES.map((m) => <option key={m.id} value={m.id}>{m.name} · {m.ticker}</option>)}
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
              <button type="submit" className="btn btn--primary btn--block">{side === 'buy' ? 'Купить' : 'Продать'} {meme.ticker} →</button>

              <div id={`${uid}-msg`} className={`form-msg${status ? (status.ok ? ' form-msg--ok' : ' form-msg--err') : ''}`} role={status && !status.ok ? 'alert' : 'status'} aria-live="polite">
                {status?.message}
              </div>
              <p className="table-note">Учебная заявка. Итоговая цена может измениться при исполнении.</p>
            </form>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Доступно', value: formatPrice(state.cash), lime: true },
              { label: `Цена ${meme.ticker}`, value: formatPrice(meme.price) },
              { label: 'Тип', value: type === 'market' ? 'Рыночная' : 'Лимитная' },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="Учебный счёт" title="Баланс и цена" delay={60}>
            <p className="aside-big">{formatPrice(state.cash)}</p>
            <p className="aside-text">{side === 'buy' ? `Доступно для покупки · ${meme.ticker} по ${formatPrice(meme.price)}` : `Доступно для продажи · ${availableUnits(state, ticker)} ${meme.ticker}`}</p>
            <div className="aside-action"><ButtonLink to="/wallet" icon="arrow-up-right">Открыть кошелёк</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title={type === 'market' ? 'Что значит рыночная?' : 'Что значит лимитная?'} delay={140}>
            <p className="aside-text">{type === 'market' ? 'Рыночная заявка исполняется по доступной цене симулятора.' : 'Лимитная заявка ждёт подходящей цены и появляется в разделе «Заявки». Под неё резервируются средства или мемы.'}</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
