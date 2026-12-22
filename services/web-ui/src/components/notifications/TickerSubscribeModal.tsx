import { useEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link } from 'react-router-dom'
import { SUBSCRIPTION_TYPE_LABELS } from '@/api/notifications'
import { SubscriptionForm } from '@/components/notifications/SubscriptionForm'
import { ButtonLink } from '@/components/ui/Button'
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

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose])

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

  const modal = (
    <div
      className="social-modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="ticker-sub-modal-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <div className="social-modal">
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
                  {formatPrice(instrument.price)}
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
                        {sub.thresholdMinor != null && (
                          <span className="mono">{formatPrice(sub.thresholdMinor / 100)}</span>
                        )}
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
      </div>
    </div>
  )

  // Портал в body: иначе position: fixed у backdrop становится относительным
  // к карточке, у которой при :hover задан transform (карточка «О меме» /
  // таблица котировок), и окно «телепортируется» при движении курсора.
  return createPortal(modal, document.body)
}
