import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { useAuth } from '@/store/AuthContext'
import { ApiError } from '@/api/auth'

export default function RegisterPage() {
  const { register, confirmEmail } = useAuth()
  const navigate = useNavigate()
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmToken, setConfirmToken] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [confirming, setConfirming] = useState(false)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    setSuccess(null)
    setSubmitting(true)
    try {
      const message = await register(displayName.trim(), email.trim(), password)
      setSuccess(message || 'Аккаунт создан. Подтвердите email по ссылке из письма.')
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось зарегистрироваться. Попробуйте ещё раз.')
    } finally {
      setSubmitting(false)
    }
  }

  async function onConfirm(e: FormEvent) {
    e.preventDefault()
    if (!confirmToken.trim()) return
    setError(null)
    setConfirming(true)
    try {
      await confirmEmail(confirmToken.trim())
      navigate('/exchange/portfolio', { replace: true })
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось подтвердить email.')
    } finally {
      setConfirming(false)
    }
  }

  return (
    <>
      <PageHero
        label="Аккаунт / Регистрация"
        title="Создать аккаунт"
        lead="Зарегистрируйся на бирже, подтверди email и получи доступ к портфелю и API-ключу для бота."
        tone="pink"
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', alignItems: 'start' }}>
          <section className="card auth-card">
            <p className="eyebrow">Регистрация</p>
            <h2 className="section-title auth-card__title">Новый игрок</h2>
            <p className="auth-card__lead">После регистрации нужно подтвердить email.</p>

            <form className="form" style={{ marginTop: 18 }} onSubmit={onSubmit}>
              {error ? <div className="form__error" role="alert">{error}</div> : null}
              {success ? <div className="form__success">{success}</div> : null}

              <label className="field">
                <span className="field__label">Никнейм</span>
                <input
                  className="field__input"
                  type="text"
                  name="displayName"
                  autoComplete="nickname"
                  placeholder="meme_trader"
                  value={displayName}
                  onChange={(e) => setDisplayName(e.target.value)}
                  minLength={2}
                  maxLength={64}
                  required
                />
              </label>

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
                  autoComplete="new-password"
                  placeholder="Минимум 8 символов"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  minLength={8}
                  maxLength={72}
                  required
                />
                <span className="field__hint">Минимум 8 символов.</span>
              </label>

              <div className="form__actions">
                <button className="btn btn--primary" type="submit" disabled={submitting}>
                  {submitting ? 'Создаём...' : 'Зарегистрироваться'}
                </button>
                <Link className="btn" to="/login">Уже есть аккаунт</Link>
              </div>
            </form>
          </section>

          <section className="card auth-card">
            <p className="eyebrow">Подтверждение</p>
            <h2 className="section-title auth-card__title">Подтвердить email</h2>
            <p className="auth-card__lead">
              Если письмо пришло, открой ссылку из него. Для локальной разработки можно вставить токен вручную.
            </p>

            <form className="form" style={{ marginTop: 18 }} onSubmit={onConfirm}>
              <label className="field">
                <span className="field__label">Токен подтверждения</span>
                <input
                  className="field__input"
                  type="text"
                  name="token"
                  placeholder="Токен из ссылки"
                  value={confirmToken}
                  onChange={(e) => setConfirmToken(e.target.value)}
                />
                <span className="field__hint">Токен — это значение параметра <code>token</code> из ссылки подтверждения.</span>
              </label>

              <div className="form__actions">
                <button className="btn" type="submit" disabled={confirming || !confirmToken.trim()}>
                  {confirming ? 'Подтверждаем...' : 'Подтвердить email'}
                </button>
              </div>
            </form>

            <p className="form__footer">
              Уже подтвердили? <Link to="/login">Войти</Link>
            </p>
          </section>
        </div>
      </div>
    </>
  )
}
