import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { ApiError } from '@/api/auth'
import {
  fetchAdminDlq,
  parseDlqPayload,
  replayAllAdminDlq,
  replayOneAdminDlq,
  runAdminDigest,
  type DigestRunResponse,
  type DlqBrowseResponse,
} from '@/api/notifications'
import { StatTiles } from '@/components/exchange/parts'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { RefreshIcon, ShieldIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'

const ADMIN_TOKEN_KEY = 'lolance_admin_token'

function getStoredAdminToken(): string {
  try {
    return typeof sessionStorage !== 'undefined' ? (sessionStorage.getItem(ADMIN_TOKEN_KEY) ?? '') : ''
  } catch {
    return ''
  }
}

export default function AdminNotificationsPage() {
  const [adminToken, setAdminToken] = useState<string>(getStoredAdminToken)
  const [tokenInput, setTokenInput] = useState('')
  const [showToken, setShowToken] = useState(false)
  const [unlocking, setUnlocking] = useState(false)
  const [authError, setAuthError] = useState<string | null>(null)

  const [digestDay, setDigestDay] = useState('')
  const [digestBusy, setDigestBusy] = useState(false)
  const [digestResult, setDigestResult] = useState<DigestRunResponse | null>(null)
  const [digestError, setDigestError] = useState<string | null>(null)

  const [dlqLimit, setDlqLimit] = useState('50')
  const [dlqData, setDlqData] = useState<DlqBrowseResponse | null>(null)
  const [dlqLoading, setDlqLoading] = useState(false)
  const [dlqError, setDlqError] = useState<string | null>(null)
  const [confirmReplayAll, setConfirmReplayAll] = useState(false)
  const [replayingAll, setReplayingAll] = useState(false)
  const [replayAllMessage, setReplayAllMessage] = useState<string | null>(null)
  const [replayingRowId, setReplayingRowId] = useState<string | null>(null)

  const [manualId, setManualId] = useState('')
  const [manualBusy, setManualBusy] = useState(false)
  const [manualError, setManualError] = useState<string | null>(null)
  const [manualSuccess, setManualSuccess] = useState<string | null>(null)

  const loadDlq = useCallback(async (token: string, limitVal = 50) => {
    setDlqLoading(true)
    setDlqError(null)
    try {
      const res = await fetchAdminDlq(token, limitVal)
      setDlqData(res)
      return true
    } catch (err: unknown) {
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        try {
          sessionStorage.removeItem(ADMIN_TOKEN_KEY)
        } catch {
          // ignore storage errors
        }
        setAdminToken('')
        setAuthError('Неверный или истёкший X-Admin-Token.')
      } else {
        setDlqError(err instanceof Error ? err.message : 'Не удалось загрузить DLQ.')
      }
      return false
    } finally {
      setDlqLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!adminToken) return
    loadDlq(adminToken, Number(dlqLimit) || 50)
  }, [adminToken, loadDlq]) // eslint-disable-line react-hooks/exhaustive-deps

  async function handleUnlock(e: FormEvent) {
    e.preventDefault()
    const trimmed = tokenInput.trim()
    if (!trimmed) {
      setAuthError('Введите X-Admin-Token.')
      return
    }
    setUnlocking(true)
    setAuthError(null)
    try {
      const res = await fetchAdminDlq(trimmed, 50)
      try {
        sessionStorage.setItem(ADMIN_TOKEN_KEY, trimmed)
      } catch {
        // ignore storage errors
      }
      setAdminToken(trimmed)
      setDlqData(res)
      setTokenInput('')
    } catch (err: unknown) {
      if (err instanceof ApiError && (err.status === 401 || err.status === 403)) {
        setAuthError('Доступ запрещён: проверьте X-Admin-Token.')
      } else {
        setAuthError(err instanceof Error ? err.message : 'Не удалось проверить X-Admin-Token.')
      }
    } finally {
      setUnlocking(false)
    }
  }

  function handleLock() {
    try {
      sessionStorage.removeItem(ADMIN_TOKEN_KEY)
    } catch {
      // ignore storage errors
    }
    setAdminToken('')
    setDlqData(null)
    setDigestResult(null)
    setReplayAllMessage(null)
    setManualSuccess(null)
  }

  async function handleRunDigest(e: FormEvent) {
    e.preventDefault()
    if (!adminToken) return
    setDigestBusy(true)
    setDigestError(null)
    setDigestResult(null)
    try {
      const res = await runAdminDigest(adminToken, digestDay || undefined)
      setDigestResult(res)
    } catch (err: unknown) {
      setDigestError(err instanceof Error ? err.message : 'Не удалось запустить дайджест.')
    } finally {
      setDigestBusy(false)
    }
  }

  async function handleReplayAll() {
    if (!adminToken) return
    setReplayingAll(true)
    setDlqError(null)
    setReplayAllMessage(null)
    try {
      const res = await replayAllAdminDlq(adminToken)
      setReplayAllMessage(`Поставлено на повторную отправку: ${res.replayedCount} сообщений.`)
      setConfirmReplayAll(false)
      await loadDlq(adminToken, Number(dlqLimit) || 50)
    } catch (err: unknown) {
      setDlqError(err instanceof Error ? err.message : 'Не удалось переотправить DLQ.')
    } finally {
      setReplayingAll(false)
    }
  }

  async function handleReplayRow(notificationId: string) {
    if (!adminToken) return
    setReplayingRowId(notificationId)
    setDlqError(null)
    setReplayAllMessage(null)
    try {
      await replayOneAdminDlq(adminToken, notificationId)
      setReplayAllMessage(`Уведомление ${notificationId} поставлено на повторную отправку.`)
      await loadDlq(adminToken, Number(dlqLimit) || 50)
    } catch (err: unknown) {
      setDlqError(err instanceof Error ? err.message : `Ошибка переотправки ${notificationId}.`)
    } finally {
      setReplayingRowId(null)
    }
  }

  async function handleManualReplay(e: FormEvent) {
    e.preventDefault()
    if (!adminToken) return
    const id = manualId.trim()
    if (!id) {
      setManualError('Укажите notificationId.')
      return
    }
    setManualBusy(true)
    setManualError(null)
    setManualSuccess(null)
    try {
      await replayOneAdminDlq(adminToken, id)
      setManualSuccess(`Уведомление ${id} поставлено на повторную отправку.`)
      setManualId('')
      await loadDlq(adminToken, Number(dlqLimit) || 50)
    } catch (err: unknown) {
      setManualError(err instanceof Error ? err.message : 'Не удалось переотправить уведомление.')
    } finally {
      setManualBusy(false)
    }
  }

  return (
    <>
      <PageHero
        label="Администрирование / Уведомления"
        title="Панель notification-service"
        lead="Ручной запуск дневного дайджеста, просмотр очереди DLQ и повторная отправка уведомлений."
        tone="lavender"
      />
      <Ticker compact />

      <main className="container" style={{ paddingBlock: 'clamp(24px, 3.2vw, 40px) clamp(40px, 5vw, 64px)' }}>
        {!adminToken ? (
          <Reveal>
            <section className="card card--pink auth-card" aria-labelledby="admin-auth-title">
              <span className="tag"><ShieldIcon width={11} height={11} /> X-Admin-Token</span>
              <h2 id="admin-auth-title" className="section-title auth-card__title" style={{ marginTop: 12 }}>
                Вход в админ-панель
              </h2>
              <p className="auth-card__lead">
                Введите административный токен сервиса уведомлений. Токен хранится только в <code>sessionStorage</code> текущей вкладки.
              </p>

              <form className="form" style={{ marginTop: 16 }} onSubmit={handleUnlock}>
                <div className="field">
                  <label className="field__label" htmlFor="admin-token-input">X-Admin-Token</label>
                  <div style={{ display: 'flex', gap: 8 }}>
                    <input
                      id="admin-token-input"
                      type={showToken ? 'text' : 'password'}
                      className="field__input mono"
                      placeholder="local-admin-token"
                      value={tokenInput}
                      onChange={(e) => setTokenInput(e.target.value)}
                      required
                    />
                    <button
                      type="button"
                      className="btn"
                      onClick={() => setShowToken((v) => !v)}
                    >
                      {showToken ? 'Скрыть' : 'Показать'}
                    </button>
                  </div>
                </div>

                {authError && <div className="form__error" role="alert">{authError}</div>}

                <div className="form__actions">
                  <button type="submit" className="btn btn--primary" disabled={unlocking}>
                    {unlocking ? 'Проверяем…' : 'Открыть панель'}
                  </button>
                </div>
              </form>
            </section>
          </Reveal>
        ) : (
          <div className="stack">
            <div className="card card--lime admin-header-bar">
              <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                <ShieldIcon width={18} height={18} />
                <strong>Админ-доступ активен</strong>
                <span className="tag tag--paper mono">notification-service</span>
              </div>
              <button type="button" className="btn btn--sm" onClick={handleLock}>
                Выйти из админки
              </button>
            </div>

            <div className="notif-grid-2">
              <section className="card card--pink" aria-labelledby="admin-digest-title">
                <p className="eyebrow">01 / POST /admin/digest/run</p>
                <h2 id="admin-digest-title" className="section-title" style={{ marginTop: 6 }}>
                  Дневной дайджест
                </h2>
                <p style={{ marginTop: 8, fontSize: '0.9rem', color: 'var(--color-muted)' }}>
                  Немедленно ставит в очередь RabbitMQ задачи дайджеста для всех активных подписчиков <code>DAILY_DIGEST</code> с привязанным Telegram.
                </p>

                <form className="form" style={{ marginTop: 14 }} onSubmit={handleRunDigest}>
                  <div className="field">
                    <label className="field__label" htmlFor="digest-day-input">Дата дайджеста (опционально)</label>
                    <input
                      id="digest-day-input"
                      type="date"
                      className="field__input mono"
                      value={digestDay}
                      onChange={(e) => setDigestDay(e.target.value)}
                    />
                    <span className="field__hint">Если не указана, используется текущая дата в часовом поясе дайджеста.</span>
                  </div>

                  {digestError && <div className="form__error" role="alert">{digestError}</div>}
                  {digestResult && (
                    <div className="form__success" role="status">
                      Дайджест за <strong>{digestResult.digestDay}</strong> запущен: в очередь поставлено{' '}
                      <strong>{digestResult.enqueuedCount}</strong> уведомлений.
                    </div>
                  )}

                  <div className="form__actions">
                    <button type="submit" className="btn btn--primary" disabled={digestBusy}>
                      {digestBusy ? 'Запускаем…' : 'Запустить дайджест'}
                    </button>
                  </div>
                </form>
              </section>

              <section className="card" aria-labelledby="admin-manual-replay-title">
                <p className="eyebrow">02 / POST /admin/dlq/&#123;id&#125;/replay</p>
                <h2 id="admin-manual-replay-title" className="section-title" style={{ marginTop: 6 }}>
                  Точечный replay по ID
                </h2>
                <p style={{ marginTop: 8, fontSize: '0.9rem', color: 'var(--color-muted)' }}>
                  Повторно ставит в очередь конкретное уведомление, если оно находится в статусе <code>FAILED_PERMANENT</code>.
                </p>

                <form className="form" style={{ marginTop: 14 }} onSubmit={handleManualReplay}>
                  <div className="field">
                    <label className="field__label" htmlFor="manual-notification-id">Notification ID</label>
                    <input
                      id="manual-notification-id"
                      type="text"
                      className="field__input mono"
                      placeholder="sub-123:trade-456"
                      value={manualId}
                      onChange={(e) => setManualId(e.target.value)}
                    />
                  </div>

                  {manualError && <div className="form__error" role="alert">{manualError}</div>}
                  {manualSuccess && <div className="form__success" role="status">{manualSuccess}</div>}

                  <div className="form__actions">
                    <button type="submit" className="btn btn--primary" disabled={manualBusy}>
                      {manualBusy ? 'Отправляем…' : 'Переотправить уведомление'}
                    </button>
                  </div>
                </form>
              </section>
            </div>

            <section className="card" aria-labelledby="admin-dlq-title">
              <div className="section-head">
                <div>
                  <p className="eyebrow">03 / GET /admin/dlq · POST /admin/dlq/replay</p>
                  <h2 id="admin-dlq-title" className="section-title" style={{ marginTop: 6 }}>
                    Очередь DLQ (notify.dlq)
                  </h2>
                </div>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10, alignItems: 'center' }}>
                  <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: '0.82rem' }}>
                    <span>Лимит:</span>
                    <input
                      type="number"
                      min={1}
                      max={500}
                      value={dlqLimit}
                      onChange={(e) => setDlqLimit(e.target.value)}
                      className="mono"
                      style={{ width: 76, padding: '6px 8px', border: 'var(--border-strong)', background: 'var(--color-cream)' }}
                    />
                  </label>
                  <button
                    type="button"
                    className="btn btn--sm"
                    disabled={dlqLoading}
                    onClick={() => loadDlq(adminToken, Number(dlqLimit) || 50)}
                  >
                    <RefreshIcon className="btn__icon" />
                    {dlqLoading ? 'Обновляем…' : 'Обновить DLQ'}
                  </button>
                  {!confirmReplayAll ? (
                    <button
                      type="button"
                      className="btn btn--primary btn--sm"
                      disabled={replayingAll || (dlqData?.count ?? 0) === 0}
                      onClick={() => setConfirmReplayAll(true)}
                    >
                      Переотправить все (Replay All)
                    </button>
                  ) : (
                    <div style={{ display: 'inline-flex', gap: 6 }}>
                      <button
                        type="button"
                        className="btn btn--primary btn--sm"
                        disabled={replayingAll}
                        onClick={handleReplayAll}
                      >
                        {replayingAll ? 'Отправляем…' : 'Подтвердить переотправку всех'}
                      </button>
                      <button
                        type="button"
                        className="btn btn--sm"
                        disabled={replayingAll}
                        onClick={() => setConfirmReplayAll(false)}
                      >
                        Отмена
                      </button>
                    </div>
                  )}
                </div>
              </div>

              <div style={{ marginTop: 14 }}>
                <StatTiles
                  tiles={[
                    { label: 'Всего в notify.dlq', value: String(dlqData?.count ?? 0), lime: true },
                    { label: 'Загружено', value: String(dlqData?.messages.length ?? 0) },
                  ]}
                />
              </div>

              {dlqError && <div className="form__error" role="alert" style={{ marginTop: 14 }}>{dlqError}</div>}
              {replayAllMessage && <div className="form__success" role="status" style={{ marginTop: 14 }}>{replayAllMessage}</div>}

              {dlqData && dlqData.messages.length === 0 ? (
                <p style={{ marginTop: 16, color: 'var(--color-muted)' }}>
                  Очередь DLQ пуста — все уведомления обработаны успешно.
                </p>
              ) : (
                <div className="dlq-list">
                  {dlqData?.messages.map((entry, idx) => {
                    const parsed = parseDlqPayload(entry.payload)
                    const notifId = parsed?.notificationId
                    return (
                      <article key={`${notifId ?? 'msg'}-${idx}`} className="dlq-card">
                        <div className="dlq-card__head">
                          <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
                            <span className="tag">{parsed?.kind ?? 'RAW'}</span>
                            <code className="mono" style={{ fontSize: '0.82rem', fontWeight: 700 }}>
                              {notifId ?? `Сообщение #${idx + 1}`}
                            </code>
                            {parsed?.attempt !== undefined && (
                              <span className="status-pill status-pill--warn">Попытка: {parsed.attempt}</span>
                            )}
                          </div>
                          {notifId && (
                            <button
                              type="button"
                              className="btn btn--sm btn--primary"
                              disabled={replayingRowId === notifId}
                              onClick={() => handleReplayRow(notifId)}
                            >
                              {replayingRowId === notifId ? 'Отправляем…' : 'Переотправить'}
                            </button>
                          )}
                        </div>

                        {parsed?.text && (
                          <p style={{ fontSize: '0.88rem' }}>{parsed.text}</p>
                        )}

                        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 14, fontSize: '0.76rem', color: 'var(--color-muted)' }} className="mono">
                          {parsed?.playerId && <span>playerId: {parsed.playerId}</span>}
                          {parsed?.createdAt && <span>createdAt: {parsed.createdAt}</span>}
                        </div>

                        <details>
                          <summary style={{ cursor: 'pointer', fontSize: '0.78rem', fontWeight: 700 }}>
                            Payload и AMQP-заголовки
                          </summary>
                          <pre className="dlq-card__pre">{entry.payload}</pre>
                          <pre className="dlq-card__pre">{JSON.stringify(entry.headers, null, 2)}</pre>
                        </details>
                      </article>
                    )
                  })}
                </div>
              )}
            </section>
          </div>
        )}
      </main>
    </>
  )
}
