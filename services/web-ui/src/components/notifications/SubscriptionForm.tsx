import { useEffect, useId, useMemo, useState, type FormEvent } from 'react'
import { ApiError } from '@/api/auth'
import {
  isMarketPriceType,
  isPriceThresholdType,
  isTradePriceType,
  MAX_ACTIVE_SUBSCRIPTIONS,
  SUBSCRIPTION_TYPE_HINTS,
  SUBSCRIPTION_TYPE_LABELS,
  TICKER_REGEX,
  type SubscriptionResponse,
  type SubscriptionType,
} from '@/api/notifications'
import { useExchange } from '@/store/ExchangeContext'
import { useNotifications } from '@/store/NotificationsContext'
import { useToast } from '@/store/ToastContext'
import { formatPrice } from '@/utils/format'

interface SubscriptionFormProps {
  lockedTicker?: string
  onCreated?: (sub: SubscriptionResponse) => void
  onGoToTelegram?: () => void
}

const ALL_TYPES: SubscriptionType[] = [
  'MARKET_PRICE_ABOVE',
  'MARKET_PRICE_BELOW',
  'PRICE_ABOVE',
  'PRICE_BELOW',
  'MY_TRADES',
  'NEWS',
  'DAILY_DIGEST',
]
const TICKER_TYPES: SubscriptionType[] = [
  'MARKET_PRICE_ABOVE',
  'MARKET_PRICE_BELOW',
  'PRICE_ABOVE',
  'PRICE_BELOW',
  'MY_TRADES',
  'NEWS',
]

export function SubscriptionForm({ lockedTicker, onCreated, onGoToTelegram }: SubscriptionFormProps) {
  const { instruments, getInstrument } = useExchange()
  const { subscriptions, telegramStatus, subscribe } = useNotifications()
  const { push: toast } = useToast()
  const uid = useId()

  const normalizedLocked = lockedTicker ? lockedTicker.trim().toUpperCase() : undefined
  const allowedTypes = normalizedLocked ? TICKER_TYPES : ALL_TYPES

  const [type, setType] = useState<SubscriptionType>('MARKET_PRICE_ABOVE')
  const [ticker, setTicker] = useState<string>(normalizedLocked ?? instruments[0]?.ticker ?? '')
  const [customTicker, setCustomTicker] = useState('')
  const [useCustomTicker, setUseCustomTicker] = useState(false)
  const [priceText, setPriceText] = useState('')
  const [priceTouched, setPriceTouched] = useState(false)
  const [oneShot, setOneShot] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)

  const needsPrice = isPriceThresholdType(type)
  const isMarket = isMarketPriceType(type)
  const isTrade = isTradePriceType(type)
  const isDigest = type === 'DAILY_DIGEST'

  const effectiveTicker = useMemo(() => {
    if (isDigest) return ''
    if (normalizedLocked) return normalizedLocked
    if (useCustomTicker) return customTicker.trim().toUpperCase()
    return ticker.trim().toUpperCase()
  }, [isDigest, normalizedLocked, useCustomTicker, customTicker, ticker])

  const selectedInstrument = useMemo(
    () => (effectiveTicker ? getInstrument(effectiveTicker) : undefined),
    [effectiveTicker, getInstrument],
  )

  const referencePrice = useMemo(() => {
    if (!selectedInstrument) return undefined
    if (isMarket) return selectedInstrument.fairPrice ?? selectedInstrument.price
    if (isTrade) return selectedInstrument.lastTradedPrice ?? selectedInstrument.price
    return selectedInstrument.price
  }, [selectedInstrument, isMarket, isTrade])

  useEffect(() => {
    if (normalizedLocked) {
      setTicker(normalizedLocked)
      setUseCustomTicker(false)
    } else if (!ticker && instruments[0]) {
      setTicker(instruments[0].ticker)
    }
  }, [normalizedLocked, instruments, ticker])

  useEffect(() => {
    if (needsPrice && referencePrice !== undefined && !priceTouched) {
      const factor = type === 'PRICE_ABOVE' || type === 'MARKET_PRICE_ABOVE' ? 1.05 : 0.95
      setPriceText((referencePrice * factor).toFixed(2))
    }
  }, [needsPrice, referencePrice, type, priceTouched])

  const activeCount = subscriptions.filter((s) => s.active).length

  function applyPercentPreset(pct: number) {
    if (referencePrice === undefined) return
    const next = Math.max(0.01, referencePrice * (1 + pct / 100))
    setPriceTouched(true)
    setPriceText(next.toFixed(2))
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    setSuccess(null)

    if (activeCount >= MAX_ACTIVE_SUBSCRIPTIONS) {
      setError(`Достигнут лимит активных подписок (${MAX_ACTIVE_SUBSCRIPTIONS}). Удалите ненужные подписки.`)
      return
    }

    let finalTicker: string | null = null
    if (needsPrice) {
      if (!effectiveTicker) {
        setError('Выберите или введите тикер инструмента.')
        return
      }
      if (!TICKER_REGEX.test(effectiveTicker)) {
        setError('Тикер должен содержать 2–16 символов: латинские буквы A–Z, цифры и дефис.')
        return
      }
      finalTicker = effectiveTicker
    } else if (!isDigest && effectiveTicker) {
      if (!TICKER_REGEX.test(effectiveTicker)) {
        setError('Тикер должен содержать 2–16 символов: латинские буквы A–Z, цифры и дефис.')
        return
      }
      finalTicker = effectiveTicker
    }

    let thresholdMinor: number | null = null
    if (needsPrice) {
      const parsed = Number(priceText.replace(',', '.'))
      if (!Number.isFinite(parsed) || parsed <= 0) {
        setError('Укажите ценовой порог больше 0.')
        return
      }
      thresholdMinor = Math.round(parsed * 100)
      if (thresholdMinor <= 0) {
        setError('Порог слишком мал (минимум 0,01 М).')
        return
      }
    }

    setSubmitting(true)
    try {
      const created = await subscribe({
        type,
        ticker: finalTicker,
        thresholdMinor,
        oneShot: needsPrice ? oneShot : false,
      })
      setSuccess(
        `Подписка создана: ${SUBSCRIPTION_TYPE_LABELS[created.type]}${created.ticker ? ` · ${created.ticker}` : ''}.`,
      )
      toast(`Подписка оформлена${created.ticker ? `: ${created.ticker}` : ''}`, { tone: 'success' })
      onCreated?.(created)
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 409) {
        setError(err.detail || 'Такая активная подписка уже существует или превышен лимит.')
      } else {
        setError(err instanceof Error ? err.message : 'Не удалось создать подписку.')
      }
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <form className="card form" onSubmit={handleSubmit} noValidate aria-labelledby={`${uid}-title`}>
      <div className="section-head">
        <div>
          <p className="eyebrow">02 / Новое уведомление</p>
          <h2 id={`${uid}-title`} className="section-title" style={{ marginTop: 6 }}>
            {normalizedLocked ? `Подписка на ${normalizedLocked}` : 'Создать подписку'}
          </h2>
        </div>
        <span className="tag tag--lavender mono">
          {activeCount} / {MAX_ACTIVE_SUBSCRIPTIONS}
        </span>
      </div>

      {telegramStatus && !telegramStatus.linked && (
        <div className="social-status-banner" style={{ display: 'flex', flexWrap: 'wrap', gap: 10, justifyContent: 'space-between', alignItems: 'center' }}>
          <span>Telegram не привязан — подписка сохранится, но сообщения не доставятся до привязки.</span>
          {onGoToTelegram && (
            <button type="button" className="btn btn--sm btn--primary" onClick={onGoToTelegram}>
              Привязать
            </button>
          )}
        </div>
      )}

      <div className="field">
        <label className="field__label" htmlFor={`${uid}-type`}>Тип уведомления</label>
        <select
          id={`${uid}-type`}
          className="field__input"
          value={type}
          onChange={(e) => {
            const next = e.target.value as SubscriptionType
            setType(next)
            setError(null)
            setSuccess(null)
          }}
        >
          <optgroup label="По цене рынка (без сделок)">
            {allowedTypes
              .filter((t) => t === 'MARKET_PRICE_ABOVE' || t === 'MARKET_PRICE_BELOW')
              .map((t) => (
                <option key={t} value={t}>
                  {SUBSCRIPTION_TYPE_LABELS[t]}
                </option>
              ))}
          </optgroup>
          <optgroup label="По реальным сделкам">
            {allowedTypes
              .filter((t) => t === 'PRICE_ABOVE' || t === 'PRICE_BELOW' || t === 'MY_TRADES')
              .map((t) => (
                <option key={t} value={t}>
                  {SUBSCRIPTION_TYPE_LABELS[t]}
                </option>
              ))}
          </optgroup>
          <optgroup label="Новости и сводки">
            {allowedTypes
              .filter((t) => t === 'NEWS' || t === 'DAILY_DIGEST')
              .map((t) => (
                <option key={t} value={t}>
                  {SUBSCRIPTION_TYPE_LABELS[t]}
                </option>
              ))}
          </optgroup>
        </select>
        <p className="field__hint">{SUBSCRIPTION_TYPE_HINTS[type]}</p>
      </div>

      {isTrade && selectedInstrument && selectedInstrument.hasTrades === false && (
        <div className="social-status-banner" role="note">
          Сделок по тикеру ещё не было — алерт сработает только после реальных сделок. Для отслеживания движения рынка выберите «Рынок: цена выше/ниже порога».
        </div>
      )}

      {!isDigest && (
        <div className="field">
          <label className="field__label" htmlFor={`${uid}-ticker`}>
            Тикер {needsPrice ? '(обязательно)' : '(опционально — пусто = все тикеры)'}
          </label>
          {normalizedLocked ? (
            <input
              id={`${uid}-ticker`}
              className="field__input mono"
              value={normalizedLocked}
              readOnly
            />
          ) : (
            <>
              {!useCustomTicker ? (
                <select
                  id={`${uid}-ticker`}
                  className="field__input"
                  value={ticker}
                  onChange={(e) => setTicker(e.target.value)}
                >
                  {!needsPrice && <option value="">Все тикеры</option>}
                  {instruments.map((m) => (
                    <option key={m.ticker} value={m.ticker}>
                      {m.ticker} · {m.name} ({formatPrice(m.price)})
                    </option>
                  ))}
                </select>
              ) : (
                <input
                  id={`${uid}-ticker`}
                  className="field__input mono"
                  placeholder="Например, CAPY или PIN-001"
                  maxLength={16}
                  value={customTicker}
                  onChange={(e) => setCustomTicker(e.target.value.toUpperCase())}
                />
              )}
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
                <button
                  type="button"
                  className="text-link"
                  style={{ fontSize: '0.78rem', background: 'none', border: 0, padding: 0, cursor: 'pointer' }}
                  onClick={() => setUseCustomTicker((v) => !v)}
                >
                  {useCustomTicker ? 'Выбрать из списка биржи' : 'Ввести тикер вручную'}
                </button>
                {selectedInstrument && referencePrice !== undefined && (
                  <span className="mono" style={{ fontSize: '0.75rem', color: 'var(--color-muted)' }}>
                    {isMarket ? 'Рыночная цена: ' : isTrade ? 'Цена последней сделки: ' : 'Текущая цена: '}
                    {formatPrice(referencePrice)}
                  </span>
                )}
              </div>
            </>
          )}
        </div>
      )}

      {needsPrice && (
        <>
          <div className="field">
            <label className="field__label" htmlFor={`${uid}-price`}>Ценовой порог, М</label>
            <input
              id={`${uid}-price`}
              className="field__input mono"
              inputMode="decimal"
              placeholder="150.00"
              value={priceText}
              onChange={(e) => {
                setPriceTouched(true)
                setPriceText(e.target.value)
              }}
            />
            {selectedInstrument && (
              <div className="preset-row">
                {[-10, -5, 5, 10].map((pct) => (
                  <button
                    key={pct}
                    type="button"
                    className="btn btn--sm"
                    onClick={() => applyPercentPreset(pct)}
                  >
                    {pct > 0 ? `+${pct}%` : `${pct}%`}
                  </button>
                ))}
              </div>
            )}
          </div>

          <label style={{ display: 'flex', alignItems: 'center', gap: 10, fontSize: '0.88rem', cursor: 'pointer' }}>
            <input
              type="checkbox"
              checked={oneShot}
              onChange={(e) => setOneShot(e.target.checked)}
            />
            <span>Одноразовая подписка (отключится после первого срабатывания)</span>
          </label>
        </>
      )}

      {error && <div className="form__error" role="alert">{error}</div>}
      {success && <div className="form__success" role="status">{success}</div>}

      <div className="form__actions">
        <button type="submit" className="btn btn--primary" disabled={submitting}>
          {submitting ? 'Сохраняем…' : 'Подписаться'}
        </button>
      </div>
    </form>
  )
}
