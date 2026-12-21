import { useEffect } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'

export default function ConfirmEmailPage() {
  const navigate = useNavigate()

  useEffect(() => {
    navigate('/register', { replace: true })
  }, [navigate])

  return (
    <>
      <PageHero
        label="Аккаунт / Подтверждение"
        title="Подтверждение email"
        lead="Подтверждение по ссылке больше не нужно: код приходит на email."
      />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <section className="card auth-card">
          <p className="eyebrow">Email</p>
          <h2 className="section-title auth-card__title">Переходим на регистрацию</h2>
          <p className="auth-card__lead">
            Откройте письмо с 6-значным кодом и введите его на странице регистрации.
          </p>
          <p style={{ marginTop: 18 }}>
            <Link className="btn btn--primary" to="/register">К регистрации</Link>
          </p>
        </section>
      </div>
    </>
  )
}