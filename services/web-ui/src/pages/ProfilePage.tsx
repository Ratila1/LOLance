import { useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { useAuth } from '@/store/AuthContext'
import { ApiError, rotateApiKey } from '@/api/auth'

export default function ProfilePage() {
  const { user, token, isAuthenticated, logout } = useAuth()
  const [apiKey, setApiKey] = useState<string | null>(null)
  const [prefix, setPrefix] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

  async function onRotate() {
    if (!token) return
    setError(null)
    setLoading(true)
    try {
      const res = await rotateApiKey(token)
      setApiKey(res.apiKey)
      setPrefix(res.prefix)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Не удалось выпустить API-ключ.')
    } finally {
      setLoading(false)
    }
  }

  return (
    <>
      <PageHero
        label="Аккаунт / Профиль"
        title="Профиль"
        lead="Данные аккаунта и API-ключ для торгового бота."
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        {!isAuthenticated ? (
          <section className="card auth-card">
            <p className="eyebrow">Профиль</p>
            <h2 className="section-title auth-card__title">Нужен вход</h2>
            <p className="auth-card__lead">Войдите, чтобы увидеть профиль и выпустить API-ключ.</p>
            <div className="form__actions" style={{ marginTop: 18 }}>
              <Link className="btn btn--primary" to="/login">Войти</Link>
              <Link className="btn" to="/register">Регистрация</Link>
            </div>
          </section>
        ) : (
          <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', alignItems: 'start' }}>
            <section className="card auth-card">
              <p className="eyebrow">Аккаунт</p>
              <h2 className="section-title auth-card__title">{user?.displayName}</h2>
              <div style={{ marginTop: 14, display: 'grid', gap: 8, fontSize: '0.9rem' }}>
                <div><strong>Email:</strong> {user?.email || '—'}</div>
                <div><strong>Player ID:</strong> <span className="mono">{user?.playerId}</span></div>
                <div><strong>Тип:</strong> {user?.kind ?? 'USER'}</div>
              </div>
              <div className="form__actions" style={{ marginTop: 18 }}>
                <button className="btn" type="button" onClick={logout}>Выйти</button>
              </div>
            </section>

            <section className="card auth-card">
              <p className="eyebrow">Торговый API</p>
              <h2 className="section-title auth-card__title">API-ключ</h2>
              <p className="auth-card__lead">
                Используйте ключ в заголовке <code>X-API-Key</code> для торговых запросов. При ротации старый ключ перестанет работать.
              </p>

              {error ? <div className="form__error" style={{ marginTop: 14 }} role="alert">{error}</div> : null}

              {apiKey ? (
                <div className="form__success" style={{ marginTop: 14 }}>
                  <div style={{ marginBottom: 8 }}><strong>Новый ключ (показывается один раз):</strong></div>
                  <code style={{ wordBreak: 'break-all', display: 'block' }}>{apiKey}</code>
                  {prefix ? <div style={{ marginTop: 8, fontSize: '0.75rem' }}>Prefix: {prefix}</div> : null}
                </div>
              ) : null}

              <div className="form__actions" style={{ marginTop: 18 }}>
                <button className="btn btn--primary" type="button" onClick={onRotate} disabled={loading}>
                  {loading ? 'Выпускаем...' : 'Выпустить / ротировать ключ'}
                </button>
              </div>
            </section>
          </div>
        )}
      </div>
    </>
  )
}
