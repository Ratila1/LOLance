import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { useAuth } from '@/store/AuthContext'
import { ApiError } from '@/api/auth'

export default function LoginPage() {
  const { login, isAuthenticated } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  const from = (location.state as { from?: string } | null)?.from ?? '/exchange/portfolio'

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    setSubmitting(true)
    try {
      await login(email.trim(), password)
      navigate(from, { replace: true })
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось войти. Попробуйте ещё раз.')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <>
      <PageHero
        label="Аккаунт / Вход"
        title="Войти в LOLance"
        lead="Войди, чтобы управлять портфелем, ставить ордера и получить API-ключ для бота."
        tone="lavender"
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <section className="card auth-card">
          <p className="eyebrow">Вход</p>
          <h2 className="section-title auth-card__title">С возвращением</h2>
          <p className="auth-card__lead">
            Используй email и пароль, указанные при регистрации.
          </p>

          {isAuthenticated ? (
            <div className="form__success" style={{ marginTop: 16 }}>
              Вы уже вошли. <Link to="/exchange/portfolio">Перейти в портфель</Link>
            </div>
          ) : null}

          <form className="form" style={{ marginTop: 18 }} onSubmit={onSubmit}>
            {error ? <div className="form__error" role="alert">{error}</div> : null}

            <label className="field">
              <span className="field__label">Email</span>
              <input
                className="field__input"
                type="email"
                name="email"
                autoComplete="email"
                placeholder="you@example.com"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                required
              />
            </label>

            <label className="field">
              <span className="field__label">Пароль</span>
              <input
                className="field__input"
                type="password"
                name="password"
                autoComplete="current-password"
                placeholder="Ваш пароль"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                required
              />
            </label>

            <div className="form__actions">
              <button className="btn btn--primary" type="submit" disabled={submitting}>
                {submitting ? 'Входим...' : 'Войти'}
              </button>
              <Link className="btn" to="/register">Регистрация</Link>
            </div>
          </form>

          <p className="form__footer">
            Нет аккаунта? <Link to="/register">Создать аккаунт</Link>
          </p>
        </section>
      </div>
    </>
  )
}
