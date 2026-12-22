import { useRef, useState, type ChangeEvent } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { ApiError, rotateApiKey } from '@/api/auth'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { SubscriptionForm } from '@/components/notifications/SubscriptionForm'
import { SubscriptionsList } from '@/components/notifications/SubscriptionsList'
import { TelegramLinkCard } from '@/components/notifications/TelegramLinkCard'
import { MiniGamesHub } from '@/components/minigames/MiniGamesHub'
import { DemoTradingGameModal } from '@/components/profile/DemoTradingGameModal'
import { ButtonLink } from '@/components/ui/Button'
import { BellIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { useNotifications } from '@/store/NotificationsContext'
import { formatInt, formatPrice } from '@/utils/format'

const FOLLOWING_STORAGE_KEY = 'lolance_social_following'
type ProfileTab = 'overview' | 'subscribe' | 'subscriptions' | 'minigames'

function resolveTab(raw: string | null): ProfileTab {
  if (raw === 'subscribe' || raw === 'subscriptions' || raw === 'minigames') return raw
  return 'overview'
}

const MAX_AVATAR_FILE_BYTES = 180_000

function userInitials(name: string | undefined): string {
  const parts = (name ?? '').trim().split(/\s+/).filter(Boolean)
  if (parts.length === 0) return '?'
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase()
  return `${parts[0][0]}${parts[1][0]}`.toUpperCase()
}

export default function ProfilePage() {
  const { user, token, isAuthenticated, updateAvatar, logout } = useAuth()
  const { instruments, holdings, cash, orders, trades, isLive } = useExchange()
  const { subscriptions, telegramStatus } = useNotifications()
  const [searchParams, setSearchParams] = useSearchParams()
  const activeTab = resolveTab(searchParams.get('tab'))

  const [apiKey, setApiKey] = useState<string | null>(null)
  const [prefix, setPrefix] = useState<string | null>(null)
  const [copied, setCopied] = useState<'id' | 'key' | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [demoGameOpen, setDemoGameOpen] = useState(false)
  const [avatarUrlInput, setAvatarUrlInput] = useState('')
  const [avatarSaving, setAvatarSaving] = useState(false)
  const [avatarMessage, setAvatarMessage] = useState<string | null>(null)
  const [avatarError, setAvatarError] = useState<string | null>(null)
  const avatarFileRef = useRef<HTMLInputElement | null>(null)

  const [following, setFollowing] = useState<string[]>(() => {
    try {
      const saved = localStorage.getItem(FOLLOWING_STORAGE_KEY)
      return saved ? (JSON.parse(saved) as string[]) : ['@капибара_на_чилле']
    } catch {
      return ['@капибара_на_чилле']
    }
  })

  const held = instruments.filter((m) => (holdings[m.ticker.toUpperCase()]?.qty ?? 0) > 0)
  const totalPortfolio = held.reduce(
    (sum, m) => sum + (holdings[m.ticker.toUpperCase()]?.qty ?? 0) * m.price,
    0,
  )

  async function saveAvatar(nextAvatarUrl: string | null, successText: string) {
    setAvatarError(null)
    setAvatarMessage(null)
    setAvatarSaving(true)
    try {
      await updateAvatar(nextAvatarUrl)
      setAvatarMessage(successText)
      setAvatarUrlInput('')
    } catch (err) {
      setAvatarError(err instanceof ApiError ? err.message : 'Не удалось обновить аватар.')
    } finally {
      setAvatarSaving(false)
    }
  }

  function onAvatarFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return
    if (!/^image\/(png|jpeg|webp|gif)$/i.test(file.type)) {
      setAvatarError('Поддерживаются PNG, JPEG, WEBP или GIF.')
      return
    }
    if (file.size > MAX_AVATAR_FILE_BYTES) {
      setAvatarError('Файл слишком большой (максимум 180 КБ).')
      return
    }
    const reader = new FileReader()
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        void saveAvatar(reader.result, 'Аватар обновлён.')
      }
    }
    reader.onerror = () => setAvatarError('Не удалось прочитать файл.')
    reader.readAsDataURL(file)
  }

  function onSaveAvatarUrl() {
    const trimmed = avatarUrlInput.trim()
    if (!trimmed) {
      setAvatarError('Укажите ссылку http(s) на изображение.')
      return
    }
    void saveAvatar(trimmed, 'Аватар обновлён.')
  }

  async function onRotate() {
    if (!token) return
    setError(null)
    setLoading(true)
    try {
      const res = await rotateApiKey(token)
      setApiKey(res.apiKey)
      setPrefix(res.prefix)
      setCopied(null)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Не удалось выпустить API-ключ.')
    } finally {
      setLoading(false)
    }
  }

  async function copyText(value: string, kind: 'id' | 'key') {
    try {
      await navigator.clipboard.writeText(value)
      setCopied(kind)
    } catch {
      setCopied(null)
    }
  }

  function removeFollowing(handle: string) {
    setFollowing((prev) => {
      const next = prev.filter((item) => item !== handle)
      try {
        localStorage.setItem(FOLLOWING_STORAGE_KEY, JSON.stringify(next))
      } catch {
        // ignore storage errors
      }
      return next
    })
  }

  function setTab(next: ProfileTab) {
    if (next === 'overview') {
      setSearchParams({}, { replace: true })
    } else {
      setSearchParams({ tab: next }, { replace: true })
    }
  }

  const activeSubsCount = subscriptions.filter((s) => s.active).length

  return (
    <>
      <PageHero
        label="Аккаунт / Профиль"
        title="Профиль"
        lead="Данные аккаунта, сводка портфеля, уведомления в Telegram и API-ключ для торгового бота."
      />
      <Ticker compact />

      <main className="container" style={{ paddingBlock: 'clamp(24px, 3.2vw, 40px) clamp(40px, 5vw, 64px)' }}>
        {!isAuthenticated ? (
          <Reveal>
            <section className="card card--pink auth-card" style={{ maxWidth: 560 }}>
              <span className="tag">Профиль</span>
              <h2 className="section-title auth-card__title" style={{ marginTop: 12 }}>Нужен вход</h2>
              <p className="auth-card__lead">
                Войдите в аккаунт LOLance, чтобы видеть свой профиль, управлять подписками и выпустить API-ключ.
              </p>
              <div className="form__actions" style={{ marginTop: 18 }}>
                <Link className="btn btn--primary" to="/login">Войти</Link>
                <Link className="btn" to="/register">Регистрация</Link>
              </div>
            </section>
          </Reveal>
        ) : (
          <div style={{ display: 'grid', gap: 22 }}>
            <div className="tabs" role="tablist" aria-label="Разделы профиля">
              <button
                type="button"
                role="tab"
                className="tab"
                aria-selected={activeTab === 'overview'}
                onClick={() => setTab('overview')}
              >
                Обзор
              </button>
              <button
                type="button"
                role="tab"
                className="tab"
                aria-selected={activeTab === 'subscribe'}
                onClick={() => setTab('subscribe')}
              >
                Подписаться
              </button>
              <button
                type="button"
                role="tab"
                className="tab"
                aria-selected={activeTab === 'subscriptions'}
                onClick={() => setTab('subscriptions')}
              >
                Мои подписки ({activeSubsCount})
              </button>
              <button
                type="button"
                role="tab"
                className="tab"
                aria-selected={activeTab === 'minigames'}
                onClick={() => setTab('minigames')}
              >
                Мини игры
              </button>
              <div style={{ marginLeft: 'auto', display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                <Link className="btn btn--sm" to="/minigames">
                  Открыть на весь экран
                </Link>
                <button
                  type="button"
                  className="btn btn--primary btn--sm"
                  onClick={() => setDemoGameOpen(true)}
                >
                  Демо счёт
                </button>
              </div>
            </div>

            {activeTab === 'overview' && (
              <>
                <section className="card card--lime notif-summary-bar" aria-label="Уведомления">
                  <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 12 }}>
                    <BellIcon width={18} height={18} />
                    <div>
                      <strong>Уведомления:</strong>{' '}
                      <span>{activeSubsCount} активн.</span>
                      {' · '}
                      <span>Telegram {telegramStatus?.linked ? `привязан (${telegramStatus.chatIdMasked ?? ''})` : 'не привязан'}</span>
                    </div>
                  </div>
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10 }}>
                    <button type="button" className="btn btn--sm btn--primary" onClick={() => setTab('subscribe')}>
                      Настроить подписку
                    </button>
                    <button type="button" className="btn btn--sm" onClick={() => setTab('subscriptions')}>
                      Мои подписки
                    </button>
                  </div>
                </section>

                <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', alignItems: 'stretch' }}>
              <Reveal>
                <section className="card" style={{ height: '100%', display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <div className="section-head">
                    <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                      <div
                        aria-label="Аватар профиля"
                        style={{
                          width: 56,
                          height: 56,
                          borderRadius: '50%',
                          overflow: 'hidden',
                          border: '2px solid var(--ink)',
                          background: 'var(--lavender)',
                          display: 'grid',
                          placeItems: 'center',
                          fontWeight: 700,
                          flexShrink: 0,
                        }}
                      >
                        {user?.avatarUrl ? (
                          <img
                            src={user.avatarUrl}
                            alt={`Аватар ${user.displayName}`}
                            style={{ width: '100%', height: '100%', objectFit: 'cover' }}
                          />
                        ) : (
                          <span>{userInitials(user?.displayName)}</span>
                        )}
                      </div>
                      <div>
                        <p className="eyebrow">01 / Аккаунт</p>
                        <h2 className="section-title" style={{ marginTop: 6 }}>{user?.displayName}</h2>
                      </div>
                    </div>
                    <span className="tag tag--lavender">{user?.kind ?? 'USER'}</span>
                  </div>

                  <div style={{ display: 'grid', gap: 8 }}>
                    <input
                      ref={avatarFileRef}
                      type="file"
                      accept="image/png,image/jpeg,image/webp,image/gif"
                      style={{ display: 'none' }}
                      aria-label="Загрузить файл аватара"
                      onChange={onAvatarFileChange}
                    />
                    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                      <input
                        type="url"
                        value={avatarUrlInput}
                        onChange={(e) => setAvatarUrlInput(e.target.value)}
                        placeholder="https://… ссылка на аватар"
                        aria-label="Ссылка на аватар"
                        style={{ flex: '1 1 180px', minWidth: 0, padding: '6px 10px', border: '2px solid var(--ink)', background: 'var(--paper)' }}
                      />
                      <button type="button" className="btn btn--sm btn--primary" onClick={onSaveAvatarUrl} disabled={avatarSaving}>
                        Сохранить
                      </button>
                      <button type="button" className="btn btn--sm" onClick={() => avatarFileRef.current?.click()} disabled={avatarSaving}>
                        Загрузить
                      </button>
                      {user?.avatarUrl && (
                        <button type="button" className="btn btn--sm" onClick={() => void saveAvatar(null, 'Аватар удалён.')} disabled={avatarSaving}>
                          Удалить
                        </button>
                      )}
                    </div>
                    {avatarError && <p role="alert" style={{ margin: 0, fontSize: '0.82rem', color: 'var(--down)' }}>{avatarError}</p>}
                    {avatarMessage && <p role="status" style={{ margin: 0, fontSize: '0.82rem', color: 'var(--up)' }}>{avatarMessage}</p>}
                  </div>

                  <div style={{ display: 'grid', gap: 10, fontSize: '0.92rem' }}>
                    <div>
                      <strong>Email:</strong> {user?.email || '—'}
                    </div>
                    <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
                      <strong>Player ID:</strong>
                      <code className="mono" style={{ fontSize: '0.8rem', wordBreak: 'break-all' }}>{user?.playerId}</code>
                      {user?.playerId && (
                        <button
                          type="button"
                          className="btn btn--sm"
                          onClick={() => copyText(user.playerId, 'id')}
                        >
                          {copied === 'id' ? 'Скопировано' : 'Копировать'}
                        </button>
                      )}
                    </div>
                  </div>

                  <div style={{ marginTop: 'auto', paddingTop: 8, display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                    <button className="btn" type="button" onClick={logout}>Выйти</button>
                  </div>
                </section>
              </Reveal>

              <Reveal delay={80}>
                <section className="card card--pink" style={{ height: '100%', display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <div className="section-head">
                    <div>
                      <p className="eyebrow">02 / Биржа</p>
                      <h2 className="section-title" style={{ marginTop: 6 }}>Портфель</h2>
                    </div>
                    <span className="tag tag--paper">{isLive ? 'Биржевой счёт' : 'Демо-счёт'}</span>
                  </div>

                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 10 }}>
                    <div className="stat-tile stat-tile--lime">
                      <p className="stat-tile__label">Активы</p>
                      <p className="stat-tile__value">{formatPrice(totalPortfolio)}</p>
                    </div>
                    <div className="stat-tile">
                      <p className="stat-tile__label">Свободно</p>
                      <p className="stat-tile__value">{formatPrice(cash)}</p>
                    </div>
                    <div className="stat-tile">
                      <p className="stat-tile__label">Мемов</p>
                      <p className="stat-tile__value">{formatInt(held.length)}</p>
                    </div>
                    <div className="stat-tile">
                      <p className="stat-tile__label">Заявок / Сделок</p>
                      <p className="stat-tile__value">{formatInt(orders.length)} / {formatInt(trades.length)}</p>
                    </div>
                  </div>

                  <div style={{ marginTop: 'auto', paddingTop: 8, display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                    <ButtonLink to="/exchange/portfolio" variant="primary" icon="arrow">
                      Открыть портфель
                    </ButtonLink>
                    <ButtonLink to="/exchange/trade" icon="arrow-up-right">
                      Торговля
                    </ButtonLink>
                  </div>
                </section>
              </Reveal>
            </div>

            <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', alignItems: 'stretch' }}>
              <Reveal delay={100}>
                <section className="card" style={{ height: '100%', display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <div>
                    <p className="eyebrow">03 / Торговый API</p>
                    <h2 className="section-title" style={{ marginTop: 6 }}>API-ключ</h2>
                  </div>
                  <p style={{ fontSize: '0.9rem', color: 'var(--color-muted)' }}>
                    Используйте ключ в заголовке <code>X-API-Key</code> для торговых запросов. При ротации старый ключ перестанет работать.
                  </p>

                  {error ? <div className="form__error" role="alert">{error}</div> : null}

                  {apiKey ? (
                    <div className="form__success">
                      <div style={{ marginBottom: 8 }}><strong>Новый ключ (показывается один раз):</strong></div>
                      <code style={{ wordBreak: 'break-all', display: 'block' }}>{apiKey}</code>
                      {prefix ? <div style={{ marginTop: 8, fontSize: '0.75rem' }}>Prefix: {prefix}</div> : null}
                      <button
                        type="button"
                        className="btn btn--sm"
                        style={{ marginTop: 10 }}
                        onClick={() => copyText(apiKey, 'key')}
                      >
                        {copied === 'key' ? 'Ключ скопирован' : 'Копировать ключ'}
                      </button>
                    </div>
                  ) : null}

                  <div style={{ marginTop: 'auto', paddingTop: 8 }}>
                    <button className="btn btn--primary" type="button" onClick={onRotate} disabled={loading}>
                      {loading ? 'Выпускаем...' : 'Выпустить / ротировать ключ'}
                    </button>
                  </div>
                </section>
              </Reveal>

              <Reveal delay={140}>
                <section className="card card--lavender" style={{ height: '100%', display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <div>
                    <p className="eyebrow">04 / Соцсеть</p>
                    <h2 className="section-title" style={{ marginTop: 6 }}>Подписки на каналы</h2>
                  </div>

                  {following.length === 0 ? (
                    <p style={{ fontSize: '0.9rem', color: 'var(--color-muted-on-lavender)' }}>
                      Вы пока не подписаны ни на один источник мемов.
                    </p>
                  ) : (
                    <ul style={{ display: 'grid', gap: 8 }}>
                      {following.map((handle) => (
                        <li
                          key={handle}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'space-between',
                            gap: 10,
                            padding: '8px 12px',
                            background: 'var(--color-paper)',
                            border: 'var(--border-strong)',
                          }}
                        >
                          <span className="mono" style={{ fontSize: '0.82rem', fontWeight: 600 }}>{handle}</span>
                          <button
                            type="button"
                            className="btn btn--sm"
                            onClick={() => removeFollowing(handle)}
                          >
                            Отписаться
                          </button>
                        </li>
                      ))}
                    </ul>
                  )}

                  <div style={{ marginTop: 'auto', paddingTop: 8 }}>
                    <ButtonLink to="/social" icon="arrow">
                      К ленте мемов
                    </ButtonLink>
                  </div>
                </section>
              </Reveal>
            </div>
              </>
            )}

            {activeTab === 'subscribe' && (
              <div className="notif-grid-2">
                <TelegramLinkCard />
                <SubscriptionForm onCreated={() => {}} />
              </div>
            )}

            {activeTab === 'subscriptions' && (
              <SubscriptionsList onCreateClick={() => setTab('subscribe')} />
            )}

            {activeTab === 'minigames' && (
              <MiniGamesHub />
            )}
          </div>
        )}
      </main>
      {demoGameOpen && (
        <DemoTradingGameModal
          playerId={user?.playerId}
          onClose={() => setDemoGameOpen(false)}
        />
      )}
    </>
  )
}
