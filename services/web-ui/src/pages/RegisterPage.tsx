import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { createPortal } from 'react-dom'
import { Link, useNavigate } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { useAuth } from '@/store/AuthContext'
import { ApiError } from '@/api/auth'

const RESEND_COOLDOWN_SECONDS = 60
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

export default function RegisterPage() {
  const { register, confirmEmail, resendVerification } = useAuth()
  const navigate = useNavigate()
  const [step, setStep] = useState<'details' | 'code'>('details')
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [code, setCode] = useState('')
  const [pendingEmail, setPendingEmail] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [resending, setResending] = useState(false)
  const [cooldown, setCooldown] = useState(0)

  useEffect(() => {
    if (cooldown <= 0) return
    const timer = setTimeout(() => setCooldown((value) => value - 1), 1000)
    return () => clearTimeout(timer)
  }, [cooldown])

  useEffect(() => {
    if (step === 'code') {
      document.getElementById('email-code-input')?.focus()
    }
  }, [step])

  function detailsError(): string | null {
    if (displayName.trim().length < 2) return 'Никнейм должен содержать минимум 2 символа.'
    if (!EMAIL_PATTERN.test(email.trim())) return 'Введите корректный email.'
    if (password.length < 8) return 'Пароль должен содержать минимум 8 символов.'
    if (password.length > 72) return 'Пароль должен быть короче 73 символов.'
    if (password !== confirmPassword) return 'Пароли не совпадают.'
    return null
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    setSuccess(null)

    const validationError = detailsError()
    if (validationError) {
      setError(validationError)
      return
    }

    setSubmitting(true)
    try {
      const message = await register(displayName.trim(), email.trim(), password)
      setPendingEmail(email.trim())
      setCode('')
      setCooldown(RESEND_COOLDOWN_SECONDS)
      setStep('code')
      setSuccess(message || 'Код подтверждения отправлен на email.')
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось зарегистрироваться. Попробуйте ещё раз.')
    } finally {
      setSubmitting(false)
    }
  }

  async function onConfirm(e: FormEvent) {
    e.preventDefault()
    if (!pendingEmail) return
    const normalizedCode = code.replace(/\D/g, '').slice(0, 6)
    if (normalizedCode.length !== 6) {
      setError('Введите 6 цифр из письма.')
      return
    }
    setError(null)
    setConfirming(true)
    try {
      await confirmEmail(pendingEmail, normalizedCode)
      navigate('/exchange/portfolio', { replace: true })
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось подтвердить email.')
    } finally {
      setConfirming(false)
    }
  }

  async function onResend() {
    if (!pendingEmail || cooldown > 0 || resending) return
    setError(null)
    setSuccess(null)
    setResending(true)
    setCooldown(RESEND_COOLDOWN_SECONDS)
    try {
      await resendVerification(pendingEmail)
      setSuccess('Запрос на повторную отправку принят. Проверьте почту (и спам).')
    } catch (err) {
      if (err instanceof ApiError) setError(err.message)
      else setError('Не удалось отправить код. Попробуйте позже.')
      setCooldown(0)
    } finally {
      setResending(false)
    }
  }

  function backToDetails() {
    setStep('details')
    setSuccess(null)
    setError(null)
    setCode('')
    setCooldown(0)
  }

  return (
    <>
      <PageHero
        label="Аккаунт / Регистрация"
        title="Создать аккаунт"
        lead="Зарегистрируйся на бирже, подтверди email 6-значным кодом из письма и получи доступ к портфелю и API-ключу для бота."
        tone="pink"
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <div style={{ display: 'grid', gap: 22, gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', alignItems: 'start' }}>
          <section className="card auth-card">
            <p className="eyebrow">Регистрация</p>
            <h2 className="section-title auth-card__title">
              {step === 'details' ? 'Новый игрок' : 'Подтверждение email'}
            </h2>
            <p className="auth-card__lead">
              {step === 'details'
                ? 'После регистрации мы отправим 6-значный код на email.'
                : 'Введите код из письма. Код действует 10 минут и можно использовать не более 5 раз.'}
            </p>

            {step === 'details' ? (
              <form className="form" style={{ marginTop: 18 }} onSubmit={onSubmit} noValidate>
                {error ? <div className="form__error" role="alert" aria-live="assertive">{error}</div> : null}
                {success ? <div className="form__success" aria-live="polite">{success}</div> : null}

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
                  />
                </label>

                <label className="field">
                  <span className="field__label">Пароль</span>
                  <input
                    className="field__input"
                    type={showPassword ? 'text' : 'password'}
                    name="password"
                    autoComplete="new-password"
                    placeholder="Минимум 8 символов"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    minLength={8}
                    maxLength={72}
                  />
                  <span className="field__hint">Минимум 8 символов, не более 72.</span>
                </label>

                <label className="field">
                  <span className="field__label">Повторить пароль</span>
                  <input
                    className="field__input"
                    type={showPassword ? 'text' : 'password'}
                    name="confirmPassword"
                    autoComplete="new-password"
                    placeholder="Повторите пароль"
                    value={confirmPassword}
                    onChange={(e) => setConfirmPassword(e.target.value)}
                    minLength={8}
                    maxLength={72}
                  />
                  {password && password !== confirmPassword ? (
                    <span className="field__error" role="alert">Пароли не совпадают.</span>
                  ) : null}
                </label>

                <label className="checkbox">
                  <input
                    type="checkbox"
                    checked={showPassword}
                    onChange={(e) => setShowPassword(e.target.checked)}
                  />
                  <span>Показать пароль</span>
                </label>

                <div className="form__actions">
                  <button className="btn btn--primary" type="submit" disabled={submitting}>
                    {submitting ? 'Создаём...' : 'Зарегистрироваться'}
                  </button>
                  <Link className="btn" to="/login">Уже есть аккаунт</Link>
                </div>
              </form>
            ) : (
              createPortal(
                <div className="modal-backdrop">
                  <div
                    className="modal"
                    role="dialog"
                    aria-modal="true"
                    aria-labelledby="email-code-title"
                  >
                    <p className="eyebrow">Шаг 2 из 2</p>
                    <h2 id="email-code-title" className="section-title auth-card__title">Код из письма</h2>
                    <p className="auth-card__lead">
                      Введите 6-значный код из письма на {pendingEmail || 'указанную email'}.
                    </p>

                    <form className="form" style={{ marginTop: 18 }} onSubmit={onConfirm} noValidate>
                      {error ? <div className="form__error" role="alert" aria-live="assertive">{error}</div> : null}
                      {success ? <div className="form__success" aria-live="polite">{success}</div> : null}

                      <label className="field">
                        <span className="field__label">Email</span>
                        <input className="field__input" type="email" value={pendingEmail} readOnly disabled />
                        <span className="field__hint">
                          Не тот email?{' '}
                          <button className="link-button" type="button" onClick={backToDetails}>
                            Изменить email
                          </button>
                        </span>
                      </label>

                      <label className="field">
                        <span className="field__label">Код из письма</span>
                        <input
                          id="email-code-input"
                          className="field__input"
                          type="text"
                          name="code"
                          inputMode="numeric"
                          autoComplete="one-time-code"
                          placeholder="123 456"
                          value={code}
                          onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                          autoFocus
                          required
                        />
                        <span className="field__hint">6 цифр из письма. Действует 10 минут, до 5 попыток.</span>
                      </label>

                      <div className="form__actions">
                        <button className="btn btn--primary" type="submit" disabled={confirming || code.length !== 6}>
                          {confirming ? 'Подтверждаем...' : 'Подтвердить email'}
                        </button>
                        <button
                          className="btn"
                          type="button"
                          onClick={onResend}
                          disabled={resending || cooldown > 0}
                        >
                          {resending
                            ? 'Отправляем...'
                            : cooldown > 0
                              ? `Отправить ещё раз (${cooldown}s)`
                              : 'Отправить код ещё раз'}
                        </button>
                      </div>
                    </form>

                    <p className="form__footer">
                      Не получили письмо? Проверьте спам.{' '}
                      <Link to="/login">Войти</Link>
                    </p>
                  </div>
                </div>,
                document.body,
              )
            )}

            {step === 'details' ? (
              <p className="form__footer">
                Уже подтвердили? <Link to="/login">Войти</Link>
              </p>
            ) : null}
          </section>
        </div>
      </div>
    </>
  )
}