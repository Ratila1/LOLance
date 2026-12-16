import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ApiError, rotateApiKey } from '@/api/auth'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { ButtonLink } from '@/components/ui/Button'
import { Reveal } from '@/components/ui/Reveal'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { formatInt, formatPrice } from '@/utils/format'

const FOLLOWING_STORAGE_KEY = 'lolance_social_following'

export default function ProfilePage() {
  const { user, token, isAuthenticated, logout } = useAuth()
  const { instruments, holdings, cash, orders, trades, isLive } = useExchange()

  const [apiKey, setApiKey] = useState<string | null>(null)
  const [prefix, setPrefix] = useState<string | null>(null)
  const [copied, setCopied] = useState<'id' | 'key' | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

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

  return (
    <>
      <PageHero
        label="Аккаунт / Профиль"
        title="Профиль"
        lead="Данные аккаунта, сводка портфеля, подписки и API-ключ для торгового бота."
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
            <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', alignItems: 'stretch' }}>
              <Reveal>
                <section className="card" style={{ height: '100%', display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <div className="section-head">
                    <div>
                      <p className="eyebrow">01 / Аккаунт</p>
                      <h2 className="section-title" style={{ marginTop: 6 }}>{user?.displayName}</h2>
                    </div>
                    <span className="tag tag--lavender">{user?.kind ?? 'USER'}</span>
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
          </div>
        )}
      </main>
    </>
  )
}
