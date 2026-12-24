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
import { FeatureTour } from '@/components/ui/FeatureTour'
import { BellIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { useSlidingIndicator } from '@/components/ui/useSlidingIndicator'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { useNotifications } from '@/store/NotificationsContext'
import { useToast } from '@/store/ToastContext'
import { formatInt, formatPrice } from '@/utils/format'

const FOLLOWING_STORAGE_KEY = 'lolance_social_following'
const NOTIFICATION_TOUR_STEPS = [
  { title: 'Подписка на событие', text: 'Выберите тип уведомления и мем: рост цены, падение, всплеск хайпа или дневной дайджест.' },
  { title: 'Telegram как канал доставки', text: 'Привяжите Telegram в карточке ниже — уведомления приходят в чат с ботом.' },
  { title: 'Управление подписками', text: 'Активные подписки можно фильтровать по типу и статусу, а лишние — удалить в один клик.' },
]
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
  const { push: toast } = useToast()
  const [tourOpen, setTourOpen] = useState(false)
  const [searchParams, setSearchParams] = useSearchParams()
  const activeTab = resolveTab(searchParams.get('tab'))
  const tabsIndicator = useSlidingIndicator<HTMLDivElement>([activeTab])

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
      toast(kind === 'key' ? 'Ключ в буфере обмена' : 'Player ID в буфере обмена', { tone: 'success' })
    } catch {
      setCopied(null)
      toast('Не удалось скопировать — проверьте доступ к буферу обмена', { tone: 'error' })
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

      <div className="container page-pad--tall">
        {!isAuthenticated ? (
          <Reveal>
            <section className="card card--pink auth-card">
              <span className="tag">Профиль</span>
              <h2 className="section-title auth-card__title mt-12">Нужен вход</h2>
              <p className="auth-card__lead">
                Войдите в аккаунт LOLance, чтобы видеть свой профиль, управлять подписками и выпустить API-ключ.
              </p>
              <div className="form__actions mt-18">
                <Link className="btn btn--primary" to="/login">Войти</Link>
                <Link className="btn" to="/register">Регистрация</Link>
              </div>
            </section>
          </Reveal>
        ) : (
          <div className="stack">
            <div ref={tabsIndicator.ref} className="tabs tabs--sliding" role="group" aria-label="Разделы профиля">
              <button
                type="button"
                className="tab"
                aria-pressed={activeTab === 'overview'}
                onClick={() => setTab('overview')}
              >
                Обзор
              </button>
              <button
                type="button"
                className="tab"
                aria-pressed={activeTab === 'subscribe'}
                onClick={() => setTab('subscribe')}
              >
                Новая подписка
              </button>
              <button
                type="button"
                className="tab"
                aria-pressed={activeTab === 'subscriptions'}
                onClick={() => setTab('subscriptions')}
              >
                Мои подписки ({activeSubsCount})
              </button>
              <button
                type="button"
                className="tab"
                aria-pressed={activeTab === 'minigames'}
                onClick={() => setTab('minigames')}
              >
                Мини игры
              </button>
              <div className="profile-tab-actions">
                <Link className="btn btn--sm" to="/minigames">
                  Лудка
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
                  <div className="row-wrap">
                    <BellIcon width={18} height={18} />
                    <div>
                      <strong>Уведомления:</strong>{' '}
                      <span>{activeSubsCount} активн.</span>
                      {' · '}
                      <span>Telegram {telegramStatus?.linked ? `привязан (${telegramStatus.chatIdMasked ?? ''})` : 'не привязан'}</span>
                    </div>
                  </div>
                  <div className="row-wrap row-wrap--md">
                    <button type="button" className="btn btn--sm btn--primary" onClick={() => setTab('subscribe')}>
                      Настроить подписку
                    </button>
                    <button type="button" className="btn btn--sm" onClick={() => setTab('subscriptions')}>
                      Мои подписки
                    </button>
                    <button type="button" className="btn btn--sm" onClick={() => setTourOpen(true)}>
                      Как это работает
                    </button>
                  </div>
                </section>

                <div className="grid-cards">
              <Reveal>
                <section className="card card--grow">
                  <div className="section-head">
                    <div className="row">
                      <div className="profile-avatar" aria-label="Аватар профиля">
                        {user?.avatarUrl ? (
                          <img
                            src={user.avatarUrl}
                            alt={`Аватар ${user.displayName}`}
                            className="profile-avatar__img"
                          />
                        ) : (
                          <span>{userInitials(user?.displayName)}</span>
                        )}
                      </div>
                      <div>
                        <p className="eyebrow">01 / Аккаунт</p>
                        <h2 className="section-title mt-6">{user?.displayName}</h2>
                      </div>
                    </div>
                    <span className="tag tag--lavender">{user?.kind ?? 'USER'}</span>
                  </div>

                  <div className="stack stack--sm">
                    <input
                      ref={avatarFileRef}
                      type="file"
                      accept="image/png,image/jpeg,image/webp,image/gif"
                      className="file-input-hidden"
                      aria-label="Загрузить файл аватара"
                      onChange={onAvatarFileChange}
                    />
                    <div className="row-wrap row-wrap--sm">
                      <input
                        type="url"
                        value={avatarUrlInput}
                        onChange={(e) => setAvatarUrlInput(e.target.value)}
                        placeholder="https://… ссылка на аватар"
                        aria-label="Ссылка на аватар"
                        className="profile-avatar-url-input"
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
                    {avatarError && <p role="alert" className="form-inline-status form-inline-status--error">{avatarError}</p>}
                    {avatarMessage && <p role="status" className="form-inline-status form-inline-status--ok">{avatarMessage}</p>}
                  </div>

                  <div className="profile-details">
                    <div>
                      <strong>Email:</strong> {user?.email || '—'}
                    </div>
                    <div className="row-wrap row-wrap--sm">
                      <strong>Player ID:</strong>
                      <code className="mono profile-player-id">{user?.playerId}</code>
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

                  <div className="card__push-bottom">
                    <button className="btn" type="button" onClick={logout}>Выйти</button>
                  </div>
                </section>
              </Reveal>

              <Reveal delay={80}>
                <section className="card card--pink card--grow">
                  <div className="section-head">
                    <div>
                      <p className="eyebrow">02 / Биржа</p>
                      <h2 className="section-title mt-6">Портфель</h2>
                    </div>
                    <span className="tag tag--paper">{isLive ? 'Биржевой счёт' : 'Демо-счёт'}</span>
                  </div>

                  <div className="grid-two">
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

                  <div className="card__push-bottom">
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

            <div className="grid-cards">
              <Reveal delay={100}>
                <section className="card card--grow">
                  <div>
                    <p className="eyebrow">03 / Торговый API</p>
                    <h2 className="section-title mt-6">API-ключ</h2>
                  </div>
                  <p className="text-sm-muted">
                    Используйте ключ в заголовке <code>X-API-Key</code> для торговых запросов. При ротации старый ключ перестанет работать.
                  </p>

                  {error ? <div className="form__error" role="alert">{error}</div> : null}

                  {apiKey ? (
                    <div className="form__success">
                      <div className="mb-8"><strong>Новый ключ (показывается один раз):</strong></div>
                      <code className="api-key-code">{apiKey}</code>
                      {prefix ? <div className="api-key-meta">Prefix: {prefix}</div> : null}
                      <button
                        type="button"
                        className="btn btn--sm mt-10"
                        onClick={() => copyText(apiKey, 'key')}
                      >
                        {copied === 'key' ? 'Ключ скопирован' : 'Копировать ключ'}
                      </button>
                    </div>
                  ) : null}

                  <div className="mt-auto pt-8">
                    <button className="btn btn--primary" type="button" onClick={onRotate} disabled={loading}>
                      {loading ? 'Выпускаем...' : 'Выпустить / ротировать ключ'}
                    </button>
                  </div>
                </section>
              </Reveal>

              <Reveal delay={140}>
                <section className="card card--lavender card--grow">
                  <div>
                    <p className="eyebrow">04 / Соцсеть</p>
                    <h2 className="section-title mt-6">Подписки на каналы</h2>
                  </div>

                  {following.length === 0 ? (
                    <p className="text-sm-muted text-muted-on-lavender">
                      Вы пока не подписаны ни на один источник мемов.
                    </p>
                  ) : (
                    <ul className="following-list">
                      {following.map((handle) => (
                        <li key={handle} className="following-list__item">
                          <span className="mono following-handle">{handle}</span>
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

                  <div className="mt-auto pt-8">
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
      </div>
      {demoGameOpen && (
        <DemoTradingGameModal
          playerId={user?.playerId}
          onClose={() => setDemoGameOpen(false)}
        />
      )}
      <FeatureTour
        open={tourOpen}
        onClose={() => setTourOpen(false)}
        title="Уведомления и Telegram"
        steps={NOTIFICATION_TOUR_STEPS}
      />
    </>
  )
}
