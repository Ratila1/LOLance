import { useState } from 'react'
import { Link } from 'react-router-dom'
import { isPriceThresholdType, SUBSCRIPTION_TYPE_LABELS } from '@/api/notifications'
import { SubscriptionForm } from '@/components/notifications/SubscriptionForm'
import { ButtonLink } from '@/components/ui/Button'
import { Dialog } from '@/components/ui/Dialog'
import { CloseIcon, TrashIcon } from '@/components/ui/icons'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { useNotifications } from '@/store/NotificationsContext'
import { changeDirection, formatChange, formatPrice } from '@/utils/format'

interface TickerSubscribeModalProps {
  ticker: string
  onClose: () => void
}

export function TickerSubscribeModal({ ticker, onClose }: TickerSubscribeModalProps) {
  const { isAuthenticated } = useAuth()
  const { getInstrument } = useExchange()
  const { subscriptionsForTicker, telegramStatus, unsubscribe } = useNotifications()
  const [deletingId, setDeletingId] = useState<string | null>(null)
  const [deleteError, setDeleteError] = useState<string | null>(null)

  const upperTicker = ticker.trim().toUpperCase()
  const instrument = getInstrument(upperTicker)
  const existing = subscriptionsForTicker(upperTicker)

  async function handleDelete(id: string) {
    setDeletingId(id)
    setDeleteError(null)
    try {
      await unsubscribe(id)
    } catch (err: unknown) {
      setDeleteError(err instanceof Error ? err.message : 'Не удалось удалить подписку.')
    } finally {
      setDeletingId(null)
    }
  }

  return (
    <Dialog className="social-modal" labelledBy="ticker-sub-modal-title" onClose={onClose} sheet>
        <div className="social-modal__head">
          <div>
            <span className="tag">Уведомления · {upperTicker}</span>
            <h2 id="ticker-sub-modal-title" className="section-title" style={{ marginTop: 8 }}>
              {instrument ? `${instrument.name} (${upperTicker})` : upperTicker}
            </h2>
            {instrument && (
              <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 10, marginTop: 6 }}>
                <span className={`status-pill ${instrument.status === 'TRADING' ? 'status-pill--ok' : 'status-pill--danger'}`}>
                  {instrument.status === 'TRADING' ? 'Торгуется' : 'Делистинг'}
                </span>
                <span className="mono" style={{ fontSize: '0.84rem' }}>
                  {instrument.hasTrades &&
                  instrument.fairPrice !== undefined &&
                  instrument.lastTradedPrice !== undefined &&
                  Math.abs(instrument.fairPrice - instrument.lastTradedPrice) >= 0.005
                    ? `Сделка: ${formatPrice(instrument.lastTradedPrice)} · Рынок: ${formatPrice(instrument.fairPrice)}`
                    : instrument.hasTrades === false
                      ? `${formatPrice(instrument.fairPrice ?? instrument.price)} (рыночная)`
                      : formatPrice(instrument.price)}
                </span>
                <span className={`change change--${changeDirection(instrument.change24h)}`} style={{ fontSize: '0.82rem' }}>
                  {formatChange(instrument.change24h)}
                </span>
              </div>
            )}
          </div>
          <button
            type="button"
            className="btn btn--sm"
            aria-label="Закрыть окно"
            onClick={onClose}
          >
            <CloseIcon width={14} height={14} />
          </button>
        </div>

        {!isAuthenticated ? (
          <div className="card card--pink">
            <p style={{ fontSize: '0.92rem' }}>
              Войдите в аккаунт LOLance, чтобы подписываться на уведомления по тикеру {upperTicker} и получать сигналы в Telegram.
            </p>
            <div className="form__actions" style={{ marginTop: 14 }}>
              <ButtonLink to="/login" variant="primary" size="md">Войти</ButtonLink>
              <ButtonLink to="/register" size="md">Регистрация</ButtonLink>
            </div>
          </div>
        ) : (
          <>
            {telegramStatus && !telegramStatus.linked && (
              <div className="social-status-banner" style={{ display: 'flex', flexWrap: 'wrap', gap: 10, justifyContent: 'space-between', alignItems: 'center' }}>
                <span>Telegram ещё не привязан — привяжите его в личном кабинете, чтобы получать сообщения.</span>
                <Link to="/profile?tab=subscribe" className="btn btn--sm btn--primary" onClick={onClose}>
                  Привязать Telegram
                </Link>
              </div>
            )}

            <SubscriptionForm lockedTicker={upperTicker} />

            {existing.length > 0 && (
              <section style={{ display: 'grid', gap: 10 }}>
                <p className="eyebrow">Текущие подписки по {upperTicker}</p>
                {deleteError && <div className="form__error" role="alert">{deleteError}</div>}
                <div className="notif-sub-list">
                  {existing.map((sub) => (
                    <div key={sub.id} className="notif-sub-row">
                      <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
                        <strong>{SUBSCRIPTION_TYPE_LABELS[sub.type]}</strong>
                        {sub.thresholdMinor != null && isPriceThresholdType(sub.type) && (
                          <span className="mono">
                            {sub.type === 'PRICE_ABOVE' || sub.type === 'MARKET_PRICE_ABOVE' ? '≥' : '≤'}{' '}
                            {formatPrice(sub.thresholdMinor / 100)}
                          </span>
                        )}
                        {sub.oneShot && <span className="tag tag--lavender">Одноразовая</span>}
                        <span className={`status-pill ${sub.active ? 'status-pill--ok' : 'status-pill--muted'}`}>
                          {sub.active ? 'Активна' : 'Неактивна'}
                        </span>
                      </div>
                      <button
                        type="button"
                        className="btn btn--sm"
                        disabled={deletingId === sub.id}
                        onClick={() => handleDelete(sub.id)}
                      >
                        <TrashIcon className="btn__icon" />
                        {deletingId === sub.id ? 'Удаляем…' : 'Удалить'}
                      </button>
                    </div>
                  ))}
                </div>
              </section>
            )}
          </>
        )}
    </Dialog>
  )
}
