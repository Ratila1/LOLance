import { useEffect, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { useAuth } from '@/store/AuthContext'
import { ApiError } from '@/api/auth'

export default function ConfirmEmailPage() {
  const [params] = useSearchParams()
  const location = useLocation()
  const hashToken = new URLSearchParams(location.hash.replace(/^#/, '')).get('token')
  const token = hashToken ?? params.get('token') ?? ''
  const { confirmEmail, isAuthenticated } = useAuth()
  const [status, setStatus] = useState<'idle' | 'loading' | 'ok' | 'error'>(token ? 'loading' : 'idle')
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!token) return
    let cancelled = false
    setStatus('loading')
    confirmEmail(token)
      .then(() => {
        if (!cancelled) setStatus('ok')
      })
      .catch((err: unknown) => {
        if (cancelled) return
        setStatus('error')
        setError(err instanceof ApiError ? err.message : 'Не удалось подтвердить email.')
      })
    return () => {
      cancelled = true
    }
  }, [token, confirmEmail])

  return (
    <>
      <PageHero
        label="Аккаунт / Подтверждение"
        title="Подтверждение email"
        lead="Подтверждаем ваш email, чтобы открыть доступ к торговле."
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <section className="card auth-card">
          <p className="eyebrow">Email</p>
          <h2 className="section-title auth-card__title">Статус подтверждения</h2>

          {!token ? (
            <div className="form__error" style={{ marginTop: 16 }} role="alert">
              Токен подтверждения не найден. Откройте ссылку из письма или вставьте токен на странице регистрации.
            </div>
          ) : null}

          {status === 'loading' ? <p style={{ marginTop: 16 }}>Подтверждаем email...</p> : null}

          {status === 'ok' || isAuthenticated ? (
            <div className="form__success" style={{ marginTop: 16 }}>
              Email подтверждён, вы вошли в аккаунт.
            </div>
          ) : null}

          {status === 'error' ? (
            <div className="form__error" style={{ marginTop: 16 }} role="alert">
              {error}
            </div>
          ) : null}

          <div className="form__actions" style={{ marginTop: 18 }}>
            <Link className="btn btn--primary" to="/exchange/portfolio">В портфель</Link>
            <Link className="btn" to="/login">Войти</Link>
          </div>
        </section>
      </div>
    </>
  )
}
