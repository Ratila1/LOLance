import { useEffect, useState } from 'react'
import {
  fetchTelegramLink,
  generateTelegramLink,
  unlinkTelegram,
  type TelegramLinkResponse,
} from '@/api/notifications'
import { RefreshIcon, SendIcon, TrashIcon } from '@/components/ui/icons'
import { useNotifications } from '@/store/NotificationsContext'

function formatRemaining(expiresAt: string | null, nowMs: number): string | null {
  if (!expiresAt) return null
  const target = Date.parse(expiresAt)
  if (Number.isNaN(target)) return null
  const diffSec = Math.max(0, Math.floor((target - nowMs) / 1000))
  if (diffSec === 0) return 'Код истёк — сгенерируйте новый'
  const min = Math.floor(diffSec / 60)
  const sec = diffSec % 60
  return `Действует ещё ${min} мин ${String(sec).padStart(2, '0')} сек`
}

export function TelegramLinkCard() {
  const { telegramStatus, refreshTelegramStatus, setTelegramStatus } = useNotifications()
  const [linkData, setLinkData] = useState<TelegramLinkResponse | null>(null)
  const [busy, setBusy] = useState<'link' | 'regen' | 'check' | 'unlink' | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [message, setMessage] = useState<string | null>(null)
  const [copied, setCopied] = useState(false)
  const [nowMs, setNowMs] = useState(() => Date.now())

  useEffect(() => {
    if (!linkData?.expiresAt) return
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [linkData?.expiresAt])

  const linked = telegramStatus?.linked ?? false

  async function handleGetLink() {
    setBusy('link')
    setError(null)
    setMessage(null)
    try {
      const res = await fetchTelegramLink()
      setLinkData(res)
      if (!res.code) {
        await refreshTelegramStatus()
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось получить код привязки.')
    } finally {
      setBusy(null)
    }
  }

  async function handleRegenerate() {
    setBusy('regen')
    setError(null)
    setMessage(null)
    try {
      const res = await generateTelegramLink()
      setLinkData(res)
      setCopied(false)
      setMessage('Новый код привязки выпущен на 10 минут.')
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось перевыпустить код.')
    } finally {
      setBusy(null)
    }
  }

  async function handleCheckStatus() {
    setBusy('check')
    setError(null)
    setMessage(null)
    try {
      await refreshTelegramStatus()
      setMessage('Статус Telegram обновлён.')
    } finally {
      setBusy(null)
    }
  }

  async function handleUnlink() {
    setBusy('unlink')
    setError(null)
    setMessage(null)
    try {
      await unlinkTelegram()
      setTelegramStatus({
        linked: false,
        chatIdMasked: null,
        botUsername: telegramStatus?.botUsername ?? null,
      })
      setLinkData(null)
      setMessage('Telegram-чат отвязан.')
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось отвязать Telegram.')
    } finally {
      setBusy(null)
    }
  }

  async function copyCommand(code: string) {
    try {
      await navigator.clipboard.writeText(`/start ${code}`)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }

  const remaining = linkData?.code ? formatRemaining(linkData.expiresAt, nowMs) : null
  const rawBotUsername =
    linkData?.botUsername ||
    telegramStatus?.botUsername ||
    (import.meta.env.VITE_TELEGRAM_BOT_USERNAME as string | undefined) ||
    ''
  const botUsername = rawBotUsername.replace(/^@/, '').trim()
  const botUrl = botUsername ? `https://t.me/${botUsername}` : null
  const deepLink = linkData?.code && botUsername ? `https://t.me/${botUsername}?start=${linkData.code}` : null

  return (
    <section className="card card--pink" aria-labelledby="tg-link-title">
      <div className="section-head">
        <div>
          <p className="eyebrow">01 / Канал доставки</p>
          <h2 id="tg-link-title" className="section-title" style={{ marginTop: 6 }}>
            Привязка Telegram
          </h2>
        </div>
        <span className={`status-pill ${linked ? 'status-pill--ok' : 'status-pill--warn'}`}>
          {linked ? 'Привязан' : 'Не привязан'}
        </span>
      </div>

      <p style={{ marginTop: 12, fontSize: '0.9rem', color: 'var(--color-muted)' }}>
        {linked
          ? `Уведомления и дневной дайджест доставляются в чат ${telegramStatus?.chatIdMasked ?? 'Telegram'}${botUsername ? ` через @${botUsername}` : ''}.`
          : 'Привяжите Telegram-чат, чтобы получать срабатывания ценовых порогов, сделки, новости и дайджест.'}
      </p>

      {error && (
        <div className="form__error" role="alert" style={{ marginTop: 12 }}>
          {error}
        </div>
      )}
      {message && (
        <div className="form__success" role="status" style={{ marginTop: 12 }}>
          {message}
        </div>
      )}

      {linkData?.code && !linked && (
        <div className="tg-code-box" style={{ marginTop: 14 }}>
          <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
            <div>
              <p className="eyebrow">Одноразовый код</p>
              <p className="tg-code-box__code">{linkData.code}</p>
            </div>
            <button
              type="button"
              className="btn btn--sm"
              onClick={() => copyCommand(linkData.code!)}
            >
              {copied ? 'Команда скопирована' : `Копировать /start ${linkData.code}`}
            </button>
          </div>
          {remaining && <p className="mono" style={{ fontSize: '0.75rem' }}>{remaining}</p>}
          {deepLink ? (
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10, alignItems: 'center' }}>
              <a
                href={deepLink}
                target="_blank"
                rel="noopener noreferrer"
                className="btn btn--primary btn--sm"
              >
                <SendIcon className="btn__icon" />
                Открыть @{botUsername}
              </a>
              <span style={{ fontSize: '0.78rem', color: 'var(--color-muted)' }}>
                или отправьте боту команду <code>/start {linkData.code}</code>
              </span>
            </div>
          ) : (
            <p style={{ fontSize: '0.8rem', color: 'var(--color-muted)' }}>
              Отправьте боту команду <code>/start {linkData.code}</code> в Telegram, затем нажмите «Проверить статус».
            </p>
          )}
        </div>
      )}

      <div style={{ marginTop: 16, display: 'flex', flexWrap: 'wrap', gap: 10 }}>
        {!linked && (
          <>
            <button
              type="button"
              className="btn btn--primary"
              onClick={handleGetLink}
              disabled={busy !== null}
            >
              <SendIcon className="btn__icon" />
              {busy === 'link' ? 'Получаем…' : 'Получить код привязки'}
            </button>
            <button
              type="button"
              className="btn"
              onClick={handleRegenerate}
              disabled={busy !== null}
            >
              {busy === 'regen' ? 'Генерируем…' : 'Новый код'}
            </button>
          </>
        )}
        {linked && botUrl && (
          <a
            href={botUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="btn btn--primary"
          >
            <SendIcon className="btn__icon" />
            Открыть бота @{botUsername}
          </a>
        )}
        {!linked && botUrl && !deepLink && (
          <a
            href={botUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="btn"
          >
            <SendIcon className="btn__icon" />
            Перейти к боту @{botUsername}
          </a>
        )}
        <button
          type="button"
          className="btn"
          onClick={handleCheckStatus}
          disabled={busy !== null}
        >
          <RefreshIcon className="btn__icon" />
          {busy === 'check' ? 'Проверяем…' : 'Проверить статус'}
        </button>
        {linked && (
          <button
            type="button"
            className="btn"
            onClick={handleUnlink}
            disabled={busy !== null}
          >
            <TrashIcon className="btn__icon" />
            {busy === 'unlink' ? 'Отвязываем…' : 'Отвязать Telegram'}
          </button>
        )}
      </div>
    </section>
  )
}
